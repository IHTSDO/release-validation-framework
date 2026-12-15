package org.ihtsdo.rvf.core.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.apache.commons.dbcp.BasicDataSource;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.jdbc.ScriptRunner;
import org.ihtsdo.otf.resourcemanager.ResourceManager;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.ihtsdo.otf.utils.ZipFileUtils;
import org.ihtsdo.rvf.config.ConditionalOnMysqlEngine;
import org.ihtsdo.rvf.core.service.config.MysqlExecutionConfig;
import org.ihtsdo.rvf.core.service.config.ReleasePackageZipLimits;
import org.ihtsdo.rvf.core.service.config.Rf2FilenameEditionConfig;
import org.ihtsdo.rvf.core.service.config.ValidationMysqlBinaryStorageConfig;
import org.ihtsdo.rvf.core.service.util.MyIsamIndexHelper;
import org.ihtsdo.rvf.core.service.util.MySqlDataTypeConverter;
import org.ihtsdo.rvf.core.service.util.RF2FileTableMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.UserPrincipal;
import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@ConditionalOnMysqlEngine
public class ReleaseDataManager {

	private static final Logger logger = LoggerFactory.getLogger(ReleaseDataManager.class);

	public static final String RVF_DB_PREFIX = "rvf_";
	private static final String VERSION_NOT_FOUND = "version not found in RVF database ";
	private static final String ZIP_FILE_EXTENSION = ".zip";
	private static final String SDI_FILE_EXTENSION = ".sdi";
	public static final String RECEIVING_RELEASE_DATA_INFO_MSG = "Receiving release data - {}";
	public static final String RELEASE_FILE_COPIED_TO_INFO_MSG = "Release file copied to : {}";
	public static final String COPY_RELEASE_FILE_WARNING_MSG = "Error copying release file to {}. Nested exception is : \n";
	public static final String SQL_SELECT = " SELECT * FROM ";
	public static final String SQL_ALTER_TABLE = "ALTER TABLE ";
	public static final String INSERT_INTO = "INSERT INTO ";
	private static final String SQL_A_WHERE_EXISTS = " a where exists ( select 1 from ";
	private static final String SQL_B_WHERE = " b where ";
	private static final String PREPARE_MYISAM_KEY_REBUILD = "SET SESSION myisam_sort_buffer_size = 268435456";
	private static final String IDENTIFIER_TABLE_PREFIX = "identifier_";

	@Value("${rvf.data.folder.location}")
	private String sctDataLocation;
	
	private File sctDataFolder;
	
	@Value("${rvf.master.schema.name}")
	private String masterSchema;
	
	@Value("${rvf.jdbc.data.myisam.folder}")
	private String mysqlDataDir;
	
    @Resource(name = "dataSource")
	private BasicDataSource dataSource;
	
	private final RvfDynamicDataSource rvfDynamicDataSource;
	
	private final Set<String> schemaNames = new HashSet<>();
	
	private final ResourceLoader cloudResourceLoader;

	private final ValidationMysqlBinaryStorageConfig mysqlBinaryStorageConfig;

	private final Rf2FilenameEditionConfig rf2FilenameEditionConfig;

	@PostConstruct
	public void init() {
		logger.info("Sct Data Location passed = {}", sctDataLocation);
		if (sctDataLocation == null || sctDataLocation.isEmpty()) {
			sctDataLocation = FileUtils.getTempDirectoryPath() + System.getProperty("file.separator") + "rvf-sct-data";
		}
		sctDataFolder = new File(sctDataLocation);
		if (!sctDataFolder.exists() && sctDataFolder.mkdirs()) {
			logger.info("Created data folder at : {}", sctDataLocation);
		}
		logger.info("Using data location as : {}", sctDataFolder.getAbsolutePath());
		fetchRvfSchemasFromDb();
	}

	@Autowired
	public ReleaseDataManager(RvfDynamicDataSource rvfDynamicDataSource, ResourceLoader cloudResourceLoader, ValidationMysqlBinaryStorageConfig mysqlBinaryStorageConfig, Rf2FilenameEditionConfig rf2FilenameEditionConfig) {
		this.rvfDynamicDataSource = rvfDynamicDataSource;
		this.cloudResourceLoader = cloudResourceLoader;
		this.mysqlBinaryStorageConfig = mysqlBinaryStorageConfig;
		this.rf2FilenameEditionConfig = rf2FilenameEditionConfig;
	}

	/**
	 * Utility method that generates a map of all known releases based on the contents of the data folder.
	 */
	private void fetchRvfSchemasFromDb() {
		try ( ResultSet catalogs = dataSource.getConnection().getMetaData().getCatalogs()) {
			while (catalogs.next()) {
				 String schemaName = catalogs.getString(1);
				if (schemaName.startsWith(RVF_DB_PREFIX)) {
					schemaNames.add(schemaName);
				}
			}
		} catch (final SQLException e) {
			logger.error("Error getting list of existing schemas. Nested exception is : \n", e.fillInStackTrace());
		}
	}

	public void dropSchema(String schemaName) throws BusinessServiceException{
		logger.info("Dropping schema {}", schemaName);
		try {
			executeDropSchema(schemaName);
		} catch (SQLException e) {
			File schemaDir = mysqlDataDir != null ? new File(mysqlDataDir, schemaName) : null;
			if (e.getMessage() == null || !e.getMessage().contains("rmdir") || schemaDir == null || !schemaDir.isDirectory()) {
				throw new BusinessServiceException("Failed to drop schema " + schemaName, e);
			}
			// MySQL has dropped every table it knows about but cannot remove the folder because other files are left in it,
			// typically .sdi files that a binary archive restore brought back under table ids that no longer exist
			logger.warn("Files unknown to MySQL were left in {}. Removing them and dropping schema {} again.", schemaDir.getPath(), schemaName);
			try {
				FileUtils.cleanDirectory(schemaDir);
				executeDropSchema(schemaName);
			} catch (IOException | SQLException retryFailure) {
				e.addSuppressed(retryFailure);
				throw new BusinessServiceException("Failed to drop schema " + schemaName, e);
			}
		}
		schemaNames.remove(schemaName);
	}

	private void executeDropSchema(String schemaName) throws SQLException {
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement()) {
			statement.execute("drop database if exists " + schemaName + ";");
		}
	}
	
	public String getRVFVersion(String product, String releaseVersion) {
		return RVF_DB_PREFIX + product + "_" + releaseVersion;
	}

	/**
	 * Method that uses a {@link InputStream}  to copy a known/published release pack into the data folder.
	 * This method is not intended to be used
	 * for uploading prospective releases since they do not need to be stored for later use.
	 *
	 */
	public boolean uploadPublishedReleaseData(final InputStream inputStream, final String fileName, final String product, final String version, final List<String> excludedRF2Files) throws BusinessServiceException {
		// copy release pack zip to data location
		logger.info(RECEIVING_RELEASE_DATA_INFO_MSG, fileName);
		final File fileDestination = new File(sctDataFolder.getAbsolutePath(), fileName);
		try (OutputStream out = new FileOutputStream(fileDestination)) {
			IOUtils.copy(inputStream, out);
			logger.info(RELEASE_FILE_COPIED_TO_INFO_MSG, fileDestination.getAbsolutePath());
		} catch (final IOException e) {
			logger.warn(COPY_RELEASE_FILE_WARNING_MSG, sctDataFolder, e);
			return false;
			
		} finally {
			IOUtils.closeQuietly(inputStream, null);
		}
		String rvfVersion = getRVFVersion(product, version);
		logger.info("RVF release version: {}", rvfVersion);
		if (schemaNames.contains(rvfVersion) ) {
			logger.info("Release version is already known in RVF and the existing one will be deleted and reloaded: {}", rvfVersion);
		}
		List<String> rf2FilesLoaded = new ArrayList<>();
		String schemaName = loadSnomedData(rvfVersion, rf2FilesLoaded, excludedRF2Files, fileDestination);
		logger.info("schemaName = {}", schemaName);
		schemaNames.add(schemaName);
		return true;
	}
	
	
	public boolean uploadReleaseDataIntoDB(final InputStream inputStream, String fileName, String schemaName, List<String> excludedRF2Files) throws BusinessServiceException {
		// copy release pack zip to data location
		logger.info(RECEIVING_RELEASE_DATA_INFO_MSG, fileName);
		final File fileDestination = new File(sctDataFolder.getAbsolutePath(), fileName);
		try (OutputStream out = new FileOutputStream(fileDestination)) {
			IOUtils.copy(inputStream, out);
			logger.info(RELEASE_FILE_COPIED_TO_INFO_MSG, fileDestination.getAbsolutePath());
		} catch (final IOException e) {
			logger.warn(COPY_RELEASE_FILE_WARNING_MSG, sctDataFolder, e);
			return false;
			
		} finally {
			IOUtils.closeQuietly(inputStream, null);
		}
		
		if (schemaNames.contains(schemaName)) {
			logger.info("Release version is already known in RVF and the existing one will be deleted and reloaded: {}", schemaName);
		}
		logger.info("Loading data into schema {}", schemaName);
		List<String> rf2FilesLoaded = new ArrayList<>();
		loadSnomedData(schemaName, rf2FilesLoaded, excludedRF2Files, fileDestination);
		logger.info("schemaName = {}", schemaName);
		return true;
	}

	public boolean uploadPublishedReleaseData(final File releasePackZip, final String product, final String version, final List<String> excludedRF2Files) throws BusinessServiceException {
		boolean result = false;
		try(InputStream inputStream = new FileInputStream(releasePackZip)) {
			 result = uploadPublishedReleaseData(inputStream, releasePackZip.getName(), product, version, excludedRF2Files);
		} catch (final IOException e) {
			logger.error("Error during upload release:" + releasePackZip.getName(), e);
		}
		return result;
	}
	
	/**
	 * Unzips the packages with no limits. Published releases are trusted, and the prospective package was checked
	 * against the zip limits when it was downloaded for the validation (see ReleaseAcquisitionService).
	 */
	public String loadSnomedData(final String versionName, List<String> rf2FilesLoaded, List<String> excludedRF2Files, final File... zipDataFile) throws BusinessServiceException {
		File outputFolder = null;
		final String createdSchemaName = versionName.startsWith(RVF_DB_PREFIX) ? versionName : RVF_DB_PREFIX + versionName;
		final long startTime = Calendar.getInstance().getTimeInMillis();
		try {
			outputFolder = new File(FileUtils.getTempDirectoryPath(), createdSchemaName);
			logger.info("Setting output folder location = {}", outputFolder.getAbsolutePath());
			if (Files.deleteIfExists(outputFolder.toPath())) {
				logger.info("Output folder already exists and will be deleted before recreating.");
			}
			if (outputFolder.mkdir()) {
				logger.info("Output folder created successfully.");
			} else {
				logger.error("Failed to create output folder.");
			}
			// extract SNOMED CT content from zip file
			for (final File zipFile : zipDataFile) {
				ZipFileUtils.extractFilesFromZipToOneFolder(zipFile, outputFolder.getAbsolutePath(), ReleasePackageZipLimits.NONE);
			}
			createSchema(createdSchemaName);
			loadReleaseFilesToDB(outputFolder, rvfDynamicDataSource, rf2FilesLoaded, createdSchemaName, excludedRF2Files);
		} catch (final RVFExecutionException | IOException e) {
			List<String> fileNames = Arrays.stream(zipDataFile).map(File::getName).toList();
			final String errorMsg = String.format("Error while loading file %s into version %s", Arrays.toString(fileNames.toArray()), versionName);
			throw new BusinessServiceException(errorMsg, e);
		}  finally {
			// remove output directory so it does not occupy space
			FileUtils.deleteQuietly(outputFolder);
		}
		logger.info("Finished loading of data in : {} seconds.", ((Calendar.getInstance().getTimeInMillis() - startTime) / 1000));
		return createdSchemaName;
	}

	private void loadReleaseFilesToDB(final File rf2TextFilesDir, final RvfDynamicDataSource dataSource, List<String> rf2FilesLoaded, String schemaName, List<String> excludedRF2Files) throws RVFExecutionException {
		if (rf2TextFilesDir != null) {
			final List<String> allExcludedRF2Files = new ArrayList<>();
            if (excludedRF2Files != null) {
                allExcludedRF2Files.addAll(excludedRF2Files);
				for (String excludedFile : excludedRF2Files) {
					allExcludedRF2Files.add(excludedFile.replace("Delta_", "Full_").replace("Delta-", "Full-"));
					allExcludedRF2Files.add(excludedFile.replace("Delta_", "Snapshot_").replace("Delta-", "Snapshot-"));
				}
			}
			final String[] rf2Files = rf2TextFilesDir.list((dir, name) ->
					name.endsWith(".txt") && (name.startsWith("der2") || name.startsWith("sct2") || name.startsWith("xder2") || name.startsWith("xsct2")) && !isExcludedFile(name, allExcludedRF2Files)
			);
			if (rf2Files != null && rf2Files.length > 0) {
				final ReleaseFileDataLoader dataLoader = new ReleaseFileDataLoader(dataSource, schemaName, new MySqlDataTypeConverter());
				dataLoader.loadFilesIntoDB(rf2TextFilesDir.getAbsolutePath(), rf2Files, rf2FilesLoaded);
			}
		}
	}

	private boolean isExcludedFile(String name, List<String> allExcludedRF2Files) {
		if (allExcludedRF2Files == null || allExcludedRF2Files.isEmpty()) return false;
		String cleanFileName  = name;
		if (cleanFileName.startsWith("x")) {
			cleanFileName = name.substring(1);
		}
		String filenameToCheck = cleanFileName.replace("sct2", "rel2").replace("der2", "rel2");
		return allExcludedRF2Files.stream().anyMatch(excludedRF2File -> filenameToCheck.contains(excludedRF2File.replaceAll("_\\d{8}.txt$", "")));
	}

	public boolean isKnownRelease(String releaseVersion) {
		if (releaseVersion == null || releaseVersion.endsWith(ZIP_FILE_EXTENSION)) {
			return false;
		}
		return schemaNames.contains(releaseVersion);
	}

	/**
	 * Returns a list of all known releases that have been uploaded into the database
	 * @return set of all releases
	 */
	public Set<String> getAllKnownReleases() {
		return this.schemaNames;
	}

	public void setSctDataLocation(final String sctDataLocationX) {
		sctDataLocation = sctDataLocationX;
	}
	
	public List<File> getZipFileForKnownRelease(final String knownVersion) {
		List<File> filesFound = new ArrayList<>();
		if (knownVersion != null ) {
			final File [] zipFiles = sctDataFolder.listFiles((dir, name) -> {
                final String[] tokens = name.split("_");
                final String lastToken = tokens[tokens.length -1];
                return lastToken.endsWith(ZIP_FILE_EXTENSION) && lastToken.contains(knownVersion);
            });
			if (zipFiles != null && zipFiles.length > 0) {
				filesFound.addAll(Arrays.asList(zipFiles));
			}
		}
		return filesFound;
	}
	
	
	
	public boolean combineKnownVersions(final String combinedVersionName, final String ... knownVersions){
		final long startTime = System.currentTimeMillis();
		logger.info("Combining known versions into {}", combinedVersionName);
		boolean isFailed = false;
		//create db schema for the combined version
		try {
			createSchema(combinedVersionName);
		} catch (Exception e) {
			isFailed = true;
			logger.error("Failed to create db schema and tables for version: {} due to ", combinedVersionName, e);
		}
		//select data from known version schema and insert into the new schema
		for (String knownSchema : knownVersions) {
			if (!isKnownRelease(knownSchema)) {
				isFailed = true;
				logger.error("Known schema doesn't exist for: {}", knownSchema);
				break;
			}
			logger.info("Adding known version {} to schema {}", knownSchema, combinedVersionName);
			for (final String tableName : getValidTableNamesFromSchema(knownSchema, null)) {
				try {
					copyData(tableName, knownSchema, combinedVersionName);
				} catch (BusinessServiceException e) {
					logger.error(" Copy data failed.", e);
					isFailed = true;
				}
			}
		}
		final long endTime = System.currentTimeMillis();
		logger.info("Time taken to combine both known versions into one schema in seconds: {}", ((endTime-startTime)/1000));
		return !isFailed;
	}
	

	/** Combine data from source schema A and B into target schema. Choose the most recent when both source schema A and B share the same key
	 * (see {@link #keyMatch}).
	 * @param tableName the table name to copy from source to target schema
	 * @param sourceSchemaA 
	 * @param sourceSchemaB
	 * @param targetSchema
	 * @throws BusinessServiceException
	 */
	private void copyData(String tableName, String sourceSchemaA, String sourceSchemaB, String targetSchema) throws BusinessServiceException {
		final String disableIndex = SQL_ALTER_TABLE + tableName + " DISABLE KEYS";
		String selectAFrom = "select a.* from ";
		String selectDataFromASql = selectAFrom + sourceSchemaA + "." + tableName + " a where not exists ( select 1 from " + sourceSchemaB + "."
				+ tableName + " c where " + keyMatch(tableName, "a", "c") + ")";
		String latestDataFromASelectSql = selectAFrom + sourceSchemaA + "." + tableName + SQL_A_WHERE_EXISTS + sourceSchemaB + "." + tableName
					+ SQL_B_WHERE + keyMatch(tableName, "a", "b") + " and cast(a.effectivetime as datetime) >= cast(b.effectivetime as datetime))";
		
		String selectDataFromBSql = selectAFrom + sourceSchemaB + "." + tableName + " a where not exists ( select 1 from " + sourceSchemaA + "."
				+ tableName + " c where " + keyMatch(tableName, "a", "c") + ")";
		String latestDataFromBSelectSql = selectAFrom + sourceSchemaB + "." + tableName + SQL_A_WHERE_EXISTS + sourceSchemaA + "." + tableName
					+ SQL_B_WHERE + keyMatch(tableName, "a", "b") + " and cast(a.effectivetime as datetime) > cast(b.effectivetime as datetime))";
		
		final String insertSql = INSERT_INTO + targetSchema + "." + tableName  + " ";
		logger.debug("Copying table {}", tableName);
		try (Connection connection = rvfDynamicDataSource.getConnection(targetSchema);
			Statement statement = connection.createStatement() ) {
			statement.execute(PREPARE_MYISAM_KEY_REBUILD);
			statement.execute(disableIndex);
			statement.execute(insertSql + selectDataFromASql);
			statement.execute(insertSql + selectDataFromBSql);
			statement.execute(insertSql + latestDataFromASelectSql);
			statement.execute(insertSql + latestDataFromBSelectSql);
			MyIsamIndexHelper.enableKeys(statement, tableName);
		} catch (final SQLException e) {
			throw new BusinessServiceException("Failed to insert data to table: " + tableName, e);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusinessServiceException("Interrupted while rebuilding indexes for table: " + tableName, e);
		}
	}

	private void copyData(String tableName, String sourceSchema, String targetSchema) throws BusinessServiceException {
		final String disableIndex = SQL_ALTER_TABLE + tableName + " DISABLE KEYS";
		final String sql = "insert into " + targetSchema + "." + tableName  + SQL_SELECT + sourceSchema + "." + tableName;
		logger.debug("Copying table {} with sql {} ", tableName, sql);
		try (Connection connection = rvfDynamicDataSource.getConnection(targetSchema);
			Statement statement = connection.createStatement() ) {
			statement.execute(PREPARE_MYISAM_KEY_REBUILD);
			statement.execute(disableIndex);
			statement.execute(sql);
			MyIsamIndexHelper.enableKeys(statement, tableName);
		} catch (final SQLException e) {
			String msg = "Failed to insert data to table: " + tableName;
			throw new BusinessServiceException(msg, e);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusinessServiceException("Interrupted while rebuilding indexes for table: " + tableName, e);
		}
	}

	private List<String> getValidTableNamesFromSchema(String schemaName, String tableNamePattern) {
		try {
			return findValidTableNamesInSchema(schemaName, tableNamePattern);
		} catch (SQLException e) {
			logger.error("Failed to select table name from db schema: {} due to ", schemaName, e);
			return new ArrayList<>();
		}
	}

	private List<String> listValidTableNamesOrFail(String schemaName, String tableNamePattern) throws BusinessServiceException {
		try {
			return findValidTableNamesInSchema(schemaName, tableNamePattern);
		} catch (SQLException e) {
			throw new BusinessServiceException("Failed to list the tables in schema " + schemaName, e);
		}
	}

	private List<String> findValidTableNamesInSchema(String schemaName, String tableNamePattern) throws SQLException {
		List<String> result = new ArrayList<>();
		Collection<String> mappedTables = RF2FileTableMapper.getAllTableNames();
		String sql = "select table_name from INFORMATION_SCHEMA.TABLES WHERE table_schema =?";
		if (tableNamePattern != null) {
			sql = sql + " and table_name like ?";
		}
		try (Connection connection = rvfDynamicDataSource.getConnection(schemaName);
			PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, schemaName);
			if (tableNamePattern != null) {
				statement.setString(2, tableNamePattern);
			}
			ResultSet resultSet = statement.executeQuery();
			while( resultSet.next()) {
				String tableName = resultSet.getString(1);
				if (mappedTables.contains(tableName)) {
					result.add(tableName);
				}
			}
		}
		return result;
	}

	public void copyTableData(String sourceVersion, String destinationVersion, 
			String tableNamePattern, List<String> excludeTableNames) throws BusinessServiceException {
		final long startTime = System.currentTimeMillis();
		StringBuilder errorMsg = new StringBuilder();
		if (!isKnownRelease(sourceVersion)) {
			errorMsg.append(VERSION_NOT_FOUND).append(sourceVersion);
		}
		if (!isKnownRelease(destinationVersion)) {
			errorMsg.append(VERSION_NOT_FOUND).append(destinationVersion);
		}
		if (!errorMsg.isEmpty()) {
			throw new BusinessServiceException(errorMsg.toString());
		}
		for (final String tableName : getValidTableNamesFromSchema(sourceVersion, tableNamePattern)) {
			if (excludeTableNames != null && excludeTableNames.contains(tableName)) {
				continue;
			}
			copyData(tableName, sourceVersion, destinationVersion);
		}
		final long endTime = System.currentTimeMillis();
		logger.info("Copy data with table name like {} from {} into {} completed in seconds {} ", 
				tableNamePattern, sourceVersion, destinationVersion, (endTime-startTime)/1000);
	}

	public void updateSnapshotTableWithDataFromDelta(String schema) throws BusinessServiceException {
		List<String> deltaTableNames = getValidTableNamesFromSchema(schema, "%_d");
		for (String deltaTbl : deltaTableNames) {
			String snapshotTbl = deltaTbl.replace("_d", "_s");
			try (Connection connection = rvfDynamicDataSource.getConnection(schema);
					Statement statement = connection.createStatement() ) {
				final String deleteSql = "delete a.* from " + schema + "." + snapshotTbl + SQL_A_WHERE_EXISTS + schema + "." + deltaTbl + SQL_B_WHERE + keyMatch(deltaTbl, "a", "b") + ")";
				logger.debug("Delete data from snapshot table sql: {}", deleteSql);
				final String insertSql = "insert into " + schema + "." + snapshotTbl  + SQL_SELECT + schema + "." + deltaTbl;
				logger.debug("Insert delta into snapshot table sql: {}", insertSql);
				statement.execute(deleteSql);
				statement.execute(insertSql);
			} catch (final SQLException e) {
				// Fail the run here rather than letting every assertion that reads this table fail later
				throw new BusinessServiceException("Failed to update table " + snapshotTbl + " with data from " + deltaTbl, e);
			}
		}
		
	}

	public void copyTableData(String sourceSchemaA, String sourceSchemaB, String destinationSchema, String tableNamePattern,
			List<String> excludeTableNames) throws BusinessServiceException {
		final long startTime = System.currentTimeMillis();
		StringBuilder errorMsg = new StringBuilder();
		if (!isKnownRelease(sourceSchemaA)) {
			errorMsg.append(VERSION_NOT_FOUND).append(sourceSchemaA);
		}
		if (!isKnownRelease(sourceSchemaB)) {
			errorMsg.append(VERSION_NOT_FOUND).append(sourceSchemaB);
		}
		if (!isKnownRelease(destinationSchema)) {
			errorMsg.append(VERSION_NOT_FOUND).append(destinationSchema);
		}
		if (!errorMsg.isEmpty()) {
			throw new BusinessServiceException(errorMsg.toString());
		}
		// An empty list for either schema would silently copy every table from the other alone.
		List<String> tablesInA = listValidTableNamesOrFail(sourceSchemaA, tableNamePattern);
		List<String> tablesInB = listValidTableNamesOrFail(sourceSchemaB, tableNamePattern);
		for (String tableName : tablesInA) {
			if (excludeTableNames != null && excludeTableNames.contains(tableName)) {
				continue;
			}
			if (tablesInB.remove(tableName)) {
				copyData(tableName, sourceSchemaA, sourceSchemaB, destinationSchema);
			} else {
				logger.info("{} has no table {}, so it is copied from {} alone", sourceSchemaB, tableName, sourceSchemaA);
				copyData(tableName, sourceSchemaA, destinationSchema);
			}
		}
		// Tables that only B has, typically because schema A was built before they were added
		for (String tableName : tablesInB) {
			if (excludeTableNames != null && excludeTableNames.contains(tableName)) {
				continue;
			}
			logger.info("{} has no table {}, so it is copied from {} alone", sourceSchemaA, tableName, sourceSchemaB);
			copyData(tableName, sourceSchemaB, destinationSchema);
		}
		final long endTime = System.currentTimeMillis();
		logger.info("Copy data with table name like {} from {} {} into {} completed in seconds {} ", 
				tableNamePattern, sourceSchemaA, sourceSchemaB, destinationSchema, (endTime-startTime)/1000);
	}

	public String createSchema(String version) throws BusinessServiceException {
		String schemaName = version.startsWith(RVF_DB_PREFIX) ? version : RVF_DB_PREFIX + version;
		logger.info("Creating db schema {}", schemaName);
		//clean and create database
		dropSchema(schemaName);
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement()) {
			String createDbStr = "create database if not exists "+ schemaName + ";";
			statement.execute(createDbStr);
		} catch (SQLException e) {
			throw new BusinessServiceException("Failed to create schema " + schemaName, e);
		}

		try {
			try (Connection connection = rvfDynamicDataSource.getConnection(schemaName);
				 Statement statement = connection.createStatement()) {
				statement.execute("use " + schemaName + ";");
			}
			try (InputStreamReader reader = new InputStreamReader(getClass().getResourceAsStream("/sql/create-tables-mysql.sql"));
				 Connection connection = rvfDynamicDataSource.getConnection(schemaName)) {
				ScriptRunner runner = new ScriptRunner(connection);
				runner.runScript(reader);
			} 
		} catch (Exception e) {
			throw new BusinessServiceException("Failed to create tables for schema " + schemaName, e);
		}
		schemaNames.add(schemaName);
		logger.info("{} is created successfully.", schemaName);
		return schemaName;
	}

	public void clearQAResult(Long runId) {
		String deleteQaResultSQL = " delete from rvf_master.qa_result where run_id = " + runId;
		try (Connection connection = dataSource.getConnection();
				Statement statement = connection.createStatement() ) {
			statement.execute(deleteQaResultSQL);
		} catch (final SQLException e) {
			logger.error("Failed to delete data from qa_result table for runId {} due to {} ", runId, e.getMessage(), e);
		}
	}

	public void truncateQAResult() {
		String truncateQaResultSQL = " truncate table rvf_master.qa_result";
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement() ) {
			statement.execute(truncateQaResultSQL);
		} catch (final SQLException e) {
			logger.error("Failed to truncate qa_result table due to {} ", e.getMessage(), e);
		}
	}
	
	public String generateBinaryArchive(String schemaName) throws BusinessServiceException {
		if (schemaName == null || !isKnownRelease(schemaName)) {
			throw new IllegalArgumentException("No schema found for " + schemaName);
		}
		File dataDir = new File(mysqlDataDir);
		File binaryFile = new File(mysqlDataDir, schemaName);
		if (!dataDir.canRead()) {
			logger.error("Can't access directory {}", dataDir.getPath());
			try {
				GroupPrincipal group = Files.readAttributes(dataDir.toPath(), PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS).group();
				UserPrincipal owner = Files.readAttributes(dataDir.toPath(), PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS).owner();
				logger.info("user group: {}", group);
				logger.info("owner : {}", owner);
				Files.setOwner(binaryFile.toPath(), owner);
				Files.getFileAttributeView(binaryFile.toPath(), PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).setGroup(group);
				Files.getFileAttributeView(binaryFile.toPath(), PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).setOwner(owner);
			} catch (IOException e) {
				throw new BusinessServiceException("Failed to fetch group principal for folder " + dataDir, e.fillInStackTrace());
			}
		}
		if (!binaryFile.exists()) {
			throw new BusinessServiceException("No mysql binary file found for " + binaryFile.getPath());
		}
	
		File archiveFile = new File(FileUtils.getTempDirectoryPath(), schemaName + ZIP_FILE_EXTENSION);
		try {
			ZipFileUtils.zip(binaryFile.getAbsolutePath(), archiveFile.getAbsolutePath());
			logger.info("Mysql binary archive file is created {}", archiveFile.getPath());
		} catch (IOException e) {
			throw new BusinessServiceException("Failed to zip binary file " + binaryFile.getAbsolutePath(), e);
		}
		try (InputStream archiveInput = new FileInputStream(archiveFile)) {
			ResourceManager resourceManager = new ResourceManager(mysqlBinaryStorageConfig, cloudResourceLoader);
			resourceManager.writeResource(archiveFile.getName(), archiveInput);
			logger.info("Mysql binary archive file {} is loaded to {}", archiveFile.getName(), mysqlBinaryStorageConfig);
		} catch (IOException e) {
			throw new BusinessServiceException("Failed to upload mysql binary archive " + archiveFile.getAbsolutePath(), e);
		}
		return archiveFile.getName();
	}

	public boolean restoreReleaseFromBinaryArchive(String schemaName) throws IOException, BusinessServiceException {
		File outputFile = null;
		try {
			ResourceManager resourceManager = new ResourceManager(mysqlBinaryStorageConfig, cloudResourceLoader);
			String archiveFileName = schemaName + ZIP_FILE_EXTENSION;
			InputStream inputStream = resourceManager.readResourceStreamOrNullIfNotExists(archiveFileName);
			if (inputStream == null) {
				logger.info("No resource available for {} via {}", archiveFileName, mysqlBinaryStorageConfig);
				return false;
			}
			outputFile = downloadFile(inputStream, archiveFileName);
			if (outputFile == null) {
				logger.error("Failed to download {} via {}", archiveFileName, mysqlBinaryStorageConfig);
				return false;
			}
			try {
				return restoreSchemaFromArchive(schemaName, outputFile);
			} catch (IOException | BusinessServiceException | RuntimeException e) {
				// Never leave an empty or partial schema behind: it would be treated as a loaded release on later runs
				logger.error("Failed to restore {} from mysql binary archive {}. The release will be loaded from its package instead.", schemaName, archiveFileName, e);
				try {
					dropSchema(schemaName);
				} catch (BusinessServiceException dropFailure) {
					dropFailure.addSuppressed(e);
					throw dropFailure;
				}
				return false;
			}
		} finally {
			if (outputFile != null) {
				FileUtils.deleteQuietly(outputFile);
			}
		}
	}

	private boolean restoreSchemaFromArchive(String schemaName, File archiveFile) throws IOException, BusinessServiceException {
		// In mysql 8 you must create database schema and tables as restoring binary files alone doesn't create schema and tables
		createSchema(schemaName);
		File outputDir = new File(mysqlDataDir, schemaName);
		Set<String> currentSdiFiles = listSdiFiles(outputDir);
		logger.info("Extracting mysql binary files from {} to {}", archiveFile.getPath(), outputDir.getPath());
		// Archives are made by RVF from published releases, so they are trusted
		ZipFileUtils.extractFilesFromZipToOneFolder(archiveFile, outputDir.getAbsolutePath(), ReleasePackageZipLimits.NONE);
		removeArchivedSdiFiles(outputDir, currentSdiFiles);
		logger.info("Mysql binary files are restored successfully in {}",  outputDir.getPath());
		if (!matchKeyFilesToTableDefinitions(schemaName)) {
			// Leave nothing half-usable behind: the caller then loads the release from its package instead
			dropSchema(schemaName);
			return false;
		}
		fetchRvfSchemasFromDb();
		return true;
	}

	private static Set<String> listSdiFiles(File schemaDir) {
		String[] names = schemaDir.list((dir, name) -> name.endsWith(SDI_FILE_EXTENSION));
		return names == null ? new HashSet<>() : new HashSet<>(Arrays.asList(names));
	}

	/**
	 * MySQL 8 names each MyISAM table's .sdi file after the table's internal id, which changes every
	 * time the table is created. The .sdi files in an archive therefore belong to tables that no longer
	 * exist; MySQL does not know about them and cannot drop the schema while they are in its folder.
	 */
	private void removeArchivedSdiFiles(File schemaDir, Set<String> currentSdiFiles) {
		for (String name : listSdiFiles(schemaDir)) {
			if (!currentSdiFiles.contains(name) && !new File(schemaDir, name).delete()) {
				logger.warn("Could not remove {} restored from the binary archive", new File(schemaDir, name).getPath());
			}
		}
	}

	/**
	 * Makes the tables restored from a binary archive usable with the table definitions the
	 * schema was just created with. An archive made before an index was added to or removed
	 * from create-tables-mysql.sql holds key files with the old indexes, and MySQL refuses to
	 * open those tables with "Incorrect key file" until their key files are rebuilt.
	 *
	 * @return {@code false} if a table could not be made usable
	 */
	private boolean matchKeyFilesToTableDefinitions(String schemaName) {
		List<String> rebuiltTables = new ArrayList<>();
		try (Connection connection = rvfDynamicDataSource.getConnection(schemaName);
			 Statement statement = connection.createStatement()) {
			List<String> tableNames = new ArrayList<>();
			try (PreparedStatement ps = connection.prepareStatement("select table_name from information_schema.tables where table_schema = ? and engine = 'MyISAM'")) {
				ps.setString(1, schemaName);
				try (ResultSet resultSet = ps.executeQuery()) {
					while (resultSet.next()) {
						tableNames.add(resultSet.getString(1));
					}
				}
			}
			if (tableNames.isEmpty()) {
				return true;
			}
			// The tables were opened while the schema was created; make MySQL reopen them from the restored files
			statement.execute("FLUSH TABLES " + String.join(", ", tableNames));
			for (String tableName : tableNames) {
				if (MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, tableName)) {
					rebuiltTables.add(tableName);
				}
			}
		} catch (SQLException e) {
			logger.error("Tables restored from the binary archive of {} cannot be used with the current table definitions.", schemaName, e);
			return false;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			logger.error("Interrupted while rebuilding key files restored from the binary archive of {}", schemaName, e);
			return false;
		}
		if (!rebuiltTables.isEmpty()) {
			logger.warn("The binary archive of {} was made with older table definitions. Rebuilt the key files of {}. "
					+ "Delete the archive to have it regenerated with the current definitions.", schemaName, rebuiltTables);
		}
		return true;
	}

	public void uploadPublishedReleaseFromStore(List<File> localReleaseFiles, String releaseFilename, String schemaName, List<String> excludedRF2Files) throws BusinessServiceException, FileNotFoundException {
		if (!CollectionUtils.isEmpty(localReleaseFiles)) {
			File releaseFile = localReleaseFiles.stream().filter(file -> releaseFilename.equals(file.getName())).findFirst().orElse(null);
			if (releaseFile != null) {
				uploadReleaseDataIntoDB(new FileInputStream(releaseFile), releaseFilename, schemaName, excludedRF2Files);
				return;
			}
		}
		// check local disk
		File uploadedFile = new File(sctDataFolder, releaseFilename);
		if (uploadedFile.exists() && uploadedFile.canRead()) {
			loadSnomedData(schemaName, new ArrayList<>(), excludedRF2Files, uploadedFile);
		}
	}

	private File downloadFile(InputStream input, String outputFilename) {
		final File fileDestination = new File(sctDataFolder.getAbsolutePath(), outputFilename);
		try (OutputStream out = new FileOutputStream(fileDestination)) {
			IOUtils.copy(input, out);
			logger.info(RELEASE_FILE_COPIED_TO_INFO_MSG, fileDestination.getAbsolutePath());
			return fileDestination;
		} catch (final IOException e) {
			logger.warn(COPY_RELEASE_FILE_WARNING_MSG, sctDataFolder, e);
			return null;
		} finally {
			IOUtils.closeQuietly(input, null);
		}
	}

	public String getEditionAndVersion(final File zipDataFile)  throws BusinessServiceException {
		String editionAndVersion = "";
		String snomedFile = "";
		List<String> zipFileList = getFileList(zipDataFile);
		Optional<String> sctOrDerFile = zipFileList.stream()
							.filter(file -> (file.contains("sct2_")
										|| file.contains("der2_"))
										&& file.endsWith(".txt"))
							.findFirst();
		if (sctOrDerFile.isEmpty()) {
			throw new BusinessServiceException("There are no RF2 files in data file: " + zipDataFile);
		}
		snomedFile = sctOrDerFile.get();
		Matcher matcher = Pattern.compile(".*_(\\d+)\\.txt").matcher(snomedFile);
		if (matcher.matches()) {
			editionAndVersion = 
				mapFilenameToEdition(snomedFile).toLowerCase() + "_"
				+ matcher.group(1);
		} else {
			throw new BusinessServiceException(
				"Could not find RF2 file with standard name in data zip file " 
				+ zipDataFile.getName());
		}
		logger.info ("Identified edition and version {} from zip file {}", editionAndVersion, zipDataFile.getName());
		return editionAndVersion;
	}

	private String mapFilenameToEdition(String name) {
		return rf2FilenameEditionConfig.mapFilenameToEdition(name);
	}

	private List<String> getFileList(final File dataFile) throws BusinessServiceException {
		try {
			return ZipFileUtils.listFiles(dataFile);
		} catch (IOException e) {
			throw new BusinessServiceException("Could not get file list from " + dataFile, e);
		}
	}

	public void insertIntoProspectiveDeltaTables(String schemaName, MysqlExecutionConfig executionConfig)  throws SQLException  {
		try (Connection connection = rvfDynamicDataSource.getConnection(schemaName)) {
			DatabaseMetaData md = connection.getMetaData();
			ResultSet rs = md.getTables(null, null, "%", null);
			Set<String> snapShotTables = new HashSet<>();
			while (rs.next()) {
				if (rs.getString(3).endsWith("_s")) {
					snapShotTables.add(rs.getString(3));
				}
			}
			if (executionConfig.isReleaseAsAnEdition() && executionConfig.isExtensionValidation()) {
				insertIntoProspectiveDeltaTablesFromDependencies(executionConfig, snapShotTables, connection);
			}
			if (executionConfig.isFirstTimeRelease()) {
				insertIntoProspectiveDeltaTablesForFirstTimeRelease(executionConfig, snapShotTables, connection);
			} else {
				insertIntoProspectiveDeltaTablesForNoneFirstTimeRelease(executionConfig, snapShotTables, connection);
			}
		}
	}

	private static void insertIntoProspectiveDeltaTablesForNoneFirstTimeRelease(MysqlExecutionConfig executionConfig, Set<String> snapShotTables, Connection connection) throws SQLException {
		for (String snapshotTable: snapShotTables) {
			String insertSQL = INSERT_INTO + snapshotTable.replaceAll("_s$","_d")
					+ SQL_SELECT + snapshotTable.replaceAll("_s$", "_f") + " a"
					+ " WHERE (a.effectivetime IS NULL OR cast(a.effectivetime as datetime) > cast('" + executionConfig.getPreviousEffectiveTime() + "' as datetime))";
			if (executionConfig.isReleaseAsAnEdition() && executionConfig.isExtensionValidation()) {
				insertSQL += notInDependencyFullClause(executionConfig, snapshotTable, connection);
			}
			try (PreparedStatement ps = connection.prepareStatement(insertSQL)) {
				logger.info(insertSQL);
				ps.execute();
			}
		}
	}

	private void insertIntoProspectiveDeltaTablesForFirstTimeRelease(MysqlExecutionConfig executionConfig, Set<String> snapShotTables, Connection connection) throws SQLException {
		String effectiveTime = StringUtils.isNotBlank(executionConfig.getEffectiveTime()) ? executionConfig.getEffectiveTime().replace("-", "") : "";
		for (String snapshotTable : snapShotTables) {
			String insertSQL = INSERT_INTO + snapshotTable.replaceAll("_s$", "_d")
					+ SQL_SELECT + snapshotTable + " a"
					+ " WHERE (a.effectivetime IS NULL OR a.effectivetime=?)";
			if (executionConfig.isReleaseAsAnEdition() && executionConfig.isExtensionValidation()) {
				insertSQL += notInDependencyFullClause(executionConfig, snapshotTable, connection);
			}
			try (PreparedStatement ps = connection.prepareStatement(insertSQL)) {
				ps.setString(1, effectiveTime);
				logger.info(insertSQL);
				ps.execute();
			}
		}
	}

	private void insertIntoProspectiveDeltaTablesFromDependencies(MysqlExecutionConfig executionConfig, Set<String> snapShotTables, Connection connection) throws SQLException {
		if (executionConfig.getCurrentDependencyToSchemeMap() != null) {
			for (Map.Entry<String, String> entry : executionConfig.getCurrentDependencyToSchemeMap().entrySet()) { // release filename - schema
				String releaseFile = entry.getKey();
				String schema = entry.getValue();
				String previousDependencyEffectiveTime = executionConfig.getCurrentDependencyToPreviousEffectiveTimeMap() != null ? executionConfig.getCurrentDependencyToPreviousEffectiveTimeMap().get(releaseFile) : null;
				insertIntoProspectiveDeltaTablesFromDependency(schema, previousDependencyEffectiveTime, snapShotTables, connection);
			}
		}
	}

	private void insertIntoProspectiveDeltaTablesFromDependency(String dependencyVersion, String previousDependencyEffectiveTime, Set<String> snapShotTables, Connection connection) throws SQLException {
		StringBuilder insertSQL;
		for (String snapshotTable : snapShotTables) {
			String fullTable = snapshotTable.replaceAll("_s$", "_f");
			String deltaTable = snapshotTable.replaceAll("_s$", "_d");
			if (!tableExists(connection, dependencyVersion, fullTable)) {
				logger.info("Dependency schema {} has no table {}, so there are no dependency rows to add to {}", dependencyVersion, fullTable, deltaTable);
				continue;
			}
			insertSQL = new StringBuilder();
			insertSQL.append(INSERT_INTO).append(deltaTable)
					.append(SQL_SELECT).append(dependencyVersion).append(".").append(fullTable).append(" a");
			if (previousDependencyEffectiveTime != null) {
				insertSQL.append(" WHERE cast(a.effectivetime as datetime) > cast('").append(previousDependencyEffectiveTime).append("' as datetime)");
			}
			String sql = insertSQL.toString();
			try (PreparedStatement ps = connection.prepareStatement(sql)) {
				logger.info(sql);
				ps.execute();
			}
		}
	}

	/**
	 * The clause that excludes rows of the prospective full table aliased {@code a}
	 * which the dependency's full table already holds, or "" when the dependency
	 * schema predates the table and so holds none of its rows.
	 */
	private static String notInDependencyFullClause(MysqlExecutionConfig executionConfig, String snapshotTable, Connection connection) throws SQLException {
		String dependencyVersion = executionConfig.getExtensionDependencyVersion();
		String fullTable = snapshotTable.replaceAll("_s$", "_f");
		if (!tableExists(connection, dependencyVersion, fullTable)) {
			logger.info("Dependency schema {} has no table {}, so no rows of it are excluded from the prospective delta", dependencyVersion, fullTable);
			return "";
		}
		return " AND NOT EXISTS (SELECT 1 FROM " + dependencyVersion + "." + fullTable + " d WHERE "
				+ keyMatch(snapshotTable, "a", "d") + " AND a.moduleid = d.moduleid AND a.effectivetime = d.effectivetime)";
	}

	private static boolean tableExists(Connection connection, String schema, String table) throws SQLException {
		try (PreparedStatement ps = connection.prepareStatement("select 1 from information_schema.tables where table_schema = ? and table_name = ?")) {
			ps.setString(1, schema);
			ps.setString(2, table);
			try (ResultSet resultSet = ps.executeQuery()) {
				return resultSet.next();
			}
		}
	}

	/**
	 * The condition that matches rows of {@code tableName} aliased {@code a} and
	 * {@code b} on the table's key. Every RF2 table is keyed on {@code id} except
	 * the Identifier file, which has no id column and is keyed on
	 * (identifierSchemeId, alternateIdentifier).
	 */
	private static String keyMatch(String tableName, String a, String b) {
		if (tableName.startsWith(IDENTIFIER_TABLE_PREFIX)) {
			return a + ".identifierschemeid=" + b + ".identifierschemeid and " + a + ".alternateidentifier=" + b + ".alternateidentifier";
		}
		return a + ".id=" + b + ".id";
	}

	public long getPublishedReleaseLastModifiedDate(Map<String, Long> releaseFileToCreationTimeMap, String publishedRelease) {
		return releaseFileToCreationTimeMap != null && releaseFileToCreationTimeMap.containsKey(publishedRelease) ? releaseFileToCreationTimeMap.get(publishedRelease) : 0L;
    }

	public long getBinaryArchiveSchemaLastModifiedDate(String schemaName) {
		ResourceManager resourceManager = new ResourceManager(mysqlBinaryStorageConfig, cloudResourceLoader);
		String archiveFileName = schemaName + ZIP_FILE_EXTENSION;
		try {
			return resourceManager.getResourceLastModifiedDate(archiveFileName);
		} catch (Exception e) {
			logger.warn("Failed to find the last modified for resource {}", schemaName, e);
			return 0L;
		}
	}

	public void insertIntoProspectiveFullTables(String schemaName) throws SQLException {
		try (Connection connection = rvfDynamicDataSource.getConnection(schemaName)) {
			DatabaseMetaData md = connection.getMetaData();
			ResultSet rs = md.getTables(null, null, "%", null);
			Set<String> snapShotTables = new HashSet<>();
			while (rs.next()) {
				if (rs.getString(3).endsWith("_s")) {
					snapShotTables.add(rs.getString(3));
				}
			}
			insertIntoProspectiveFullTables(snapShotTables, connection);
		}
	}

	private void insertIntoProspectiveFullTables(Set<String> snapShotTables, Connection connection) throws SQLException {
		for (String snapshotTable: snapShotTables) {
			String fullTable = snapshotTable.replaceAll("_s$","_f");
			StringBuilder insertSQL = new StringBuilder();
			insertSQL.append(INSERT_INTO).append(fullTable).append(SQL_SELECT).append(snapshotTable);
			try (PreparedStatement ps = connection.prepareStatement(insertSQL.toString())) {
				ps.execute();
			}
		}
	}
}
