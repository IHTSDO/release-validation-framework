package org.ihtsdo.rvf.core.service;

import org.apache.commons.dbcp.BasicDataSource;
import org.apache.commons.io.FileUtils;
import org.ihtsdo.otf.resourcemanager.ResourceManager;
import org.ihtsdo.rvf.configuration.IntegrationTest;
import org.ihtsdo.rvf.core.service.config.ValidationMysqlBinaryStorageConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ResourceLoader;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.annotation.Resource;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseDataManagerIntegrationTest extends IntegrationTest {
	@Resource(name = "dataSource")
	private BasicDataSource dataSource;
	@Autowired
	private ReleaseDataManager releaseDataManager;
	@Autowired
	private ValidationMysqlBinaryStorageConfig mysqlBinaryStorageConfig;
	@Autowired
	private ResourceLoader cloudResourceLoader;

	@Test
	void testLoadSctData() throws Exception {
		assert dataSource != null;

		URL url = getClass().getResource("/SnomedCT_Release_INT_20140131.zip");
		assertNotNull(url);
		final File inputFile = new File(url.toURI());
		assertNotNull(inputFile);
		final String versionName = "20140131";
		List<String> rf2FilesLoaded = new ArrayList<>();
		final String schemaName = releaseDataManager.loadSnomedData(versionName, rf2FilesLoaded, Collections.emptyList(), inputFile);
		try (
				Connection connection = dataSource.getConnection();
				ResultSet catalogs = connection.getMetaData().getCatalogs()) {
			boolean exists = false;
			while (catalogs.next()) {
				final String catalogName = catalogs.getString(1);
				if(catalogName.equals(schemaName)){
					exists = true;
					break;
				}
			}
			assertTrue(exists, "Schema name must exist : " + schemaName);
			assertNotNull(releaseDataManager.getZipFileForKnownRelease(versionName));
		}
	}

	@org.junit.jupiter.api.Test
	void testUploadSctData() throws Exception {
		assert dataSource != null;
		URL url = getClass().getResource("/SnomedCT_Release_INT_20140131.zip");
		assertNotNull(url);
		final File inputFile = new File(url.toURI());
		assertNotNull(inputFile);
		final boolean writeSucess =releaseDataManager.uploadPublishedReleaseData(inputFile, "int", "20140131", Collections.emptyList());
		assertTrue(writeSucess, "Upload must have been successful");

		assertTrue(releaseDataManager.isKnownRelease("rvf_int_20140131"), "Schema name for release 20140131 must be known to data manager ");

		assertTrue(releaseDataManager.getAllKnownReleases().contains("rvf_int_20140131"), "Relese 20140131 must exist in all known releases ");
	}

	/**
	 * RF2 files are loaded by position, so the identifier tables declare their
	 * columns in the order of the RF2 Identifier file:
	 * alternateIdentifier, effectiveTime, active, moduleId, identifierSchemeId, referencedComponentId.
	 */
	@Test
	void testIdentifierFileIsLoadedIntoItsColumns() throws Exception {
		File dir = Files.createTempDirectory("rvf-identifier").toFile();
		File zip = new File(dir, "SnomedCT_IdentifierTest_INT_20250131.zip");
		try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
			out.putNextEntry(new ZipEntry("SnomedCT_IdentifierTest_INT_20250131/Snapshot/Terminology/sct2_Identifier_Snapshot_INT_20250131.txt"));
			out.write(("alternateIdentifier\teffectiveTime\tactive\tmoduleId\tidentifierSchemeId\treferencedComponentId\r\n"
					+ "ALT-1\t20250131\t1\t900000000000207008\t900000000000002006\t138875005\r\n").getBytes(StandardCharsets.UTF_8));
			out.closeEntry();
		}
		String schemaName = releaseDataManager.loadSnomedData("identifier_load_test", new ArrayList<>(), Collections.emptyList(), zip);
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement();
			 ResultSet resultSet = statement.executeQuery("select alternateidentifier, effectivetime, active, moduleid, identifierschemeid, referencedcomponentid from "
					 + schemaName + ".identifier_s")) {
			assertTrue(resultSet.next(), "the Identifier row must be loaded");
			assertEquals("ALT-1", resultSet.getString(1));
			assertEquals("20250131", resultSet.getString(2));
			assertEquals("1", resultSet.getString(3));
			assertEquals(900000000000207008L, resultSet.getLong(4));
			assertEquals(900000000000002006L, resultSet.getLong(5));
			assertEquals(138875005L, resultSet.getLong(6));
		} finally {
			releaseDataManager.dropSchema(schemaName);
			FileUtils.deleteQuietly(dir);
		}
	}

	/**
	 * The columns follow the headers of the SNOMED CT-AU files these tables were added for.
	 */
	@Test
	void testExtendedAssociationAndAttributeValueMapAreLoadedIntoNamedColumns() throws Exception {
		File dir = Files.createTempDirectory("rvf-au-refsets").toFile();
		File zip = new File(dir, "SnomedCT_RefsetTest_AU1000036_20260930.zip");
		String root = "SnomedCT_RefsetTest_AU1000036_20260930/Snapshot/Refset/";
		try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
			out.putNextEntry(new ZipEntry(root + "Content/der2_ccRefset_ExtendedAssociationSnapshot_AU1000036_20260930.txt"));
			out.write(("id\teffectiveTime\tactive\tmoduleId\trefsetId\treferencedComponentId\ttargetAdministeredForm\ttargetManufacturedForm\r\n"
					+ "11111111-1111-1111-1111-111111111111\t20260930\t1\t32506021000036107\t810501000168103\t21000168102\t31000168104\t41000168107\r\n").getBytes(StandardCharsets.UTF_8));
			out.closeEntry();
			out.putNextEntry(new ZipEntry(root + "Map/der2_csRefset_AttributeValueMapSnapshot_AU1000036_20260930.txt"));
			out.write(("id\teffectiveTime\tactive\tmoduleId\trefsetId\treferencedComponentId\tmapType\ttargetSnomedCtSubstance\r\n"
					+ "22222222-2222-2222-2222-222222222222\t20260930\t1\t32506021000036107\t281000036105\t51000168100\t291000036107\t10020007\r\n").getBytes(StandardCharsets.UTF_8));
			out.closeEntry();
		}
		String schemaName = releaseDataManager.loadSnomedData("au_refset_load_test", new ArrayList<>(), Collections.emptyList(), zip);
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement()) {
			try (ResultSet resultSet = statement.executeQuery("select targetadministeredform, targetmanufacturedform from "
					+ schemaName + ".extendedassociation_s")) {
				assertTrue(resultSet.next(), "the ExtendedAssociation row must be loaded");
				assertEquals("31000168104", resultSet.getString(1));
				assertEquals("41000168107", resultSet.getString(2));
			}
			try (ResultSet resultSet = statement.executeQuery("select maptype, targetsnomedctsubstance from "
					+ schemaName + ".attributevaluemap_s")) {
				assertTrue(resultSet.next(), "the AttributeValueMap row must be loaded");
				assertEquals("291000036107", resultSet.getString(1));
				assertEquals("10020007", resultSet.getString(2));
			}
		} finally {
			releaseDataManager.dropSchema(schemaName);
			FileUtils.deleteQuietly(dir);
		}
	}

	/**
	 * Annotation refsets are loaded by position. Component files are
	 * languageDialectCode, typeId, value. Member files insert referencedMemberId
	 * ahead of those three columns.
	 */
	@Test
	void testAnnotationRefsetsAreLoadedIntoNamedColumns() throws Exception {
		File dir = Files.createTempDirectory("rvf-annotation-refsets").toFile();
		File zip = new File(dir, "SnomedCT_AnnotationTest_INT_20231201.zip");
		String root = "SnomedCT_AnnotationTest_INT_20231201/Snapshot/Refset/Metadata/";
		try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
			out.putNextEntry(new ZipEntry(root + "der2_scsRefset_ComponentAnnotationStringValueSnapshot_INT_20231201.txt"));
			out.write(("id\teffectiveTime\tactive\tmoduleId\trefsetId\treferencedComponentId\tlanguageDialectCode\ttypeId\tvalue\r\n"
					+ "11111111-1111-1111-1111-111111111111\t20231201\t1\t900000000000207008\t1292992004\t138875005\ten\t1295447006\tcomponent note\r\n").getBytes(StandardCharsets.UTF_8));
			out.closeEntry();
			out.putNextEntry(new ZipEntry(root + "der2_sscsRefset_MemberAnnotationStringValueSnapshot_INT_20231201.txt"));
			out.write(("id\teffectiveTime\tactive\tmoduleId\trefsetId\treferencedComponentId\treferencedMemberId\tlanguageDialectCode\ttypeId\tvalue\r\n"
					+ "22222222-2222-2222-2222-222222222222\t20231201\t1\t900000000000207008\t1292995002\t138875005\t33333333-3333-3333-3333-333333333333\t\t1295447006\tmember note\r\n").getBytes(StandardCharsets.UTF_8));
			out.closeEntry();
		}
		String schemaName = releaseDataManager.loadSnomedData("annotation_refset_load_test", new ArrayList<>(), Collections.emptyList(), zip);
		try (Connection connection = dataSource.getConnection();
			 Statement statement = connection.createStatement()) {
			try (ResultSet resultSet = statement.executeQuery("select referencedcomponentid, languagedialectcode, typeid, value from "
					+ schemaName + ".componentannotationstringvaluerefset_s")) {
				assertTrue(resultSet.next(), "the component annotation row must be loaded");
				assertEquals(138875005L, resultSet.getLong(1));
				assertEquals("en", resultSet.getString(2));
				assertEquals(1295447006L, resultSet.getLong(3));
				assertEquals("component note", resultSet.getString(4));
			}
			try (ResultSet resultSet = statement.executeQuery("select referencedmemberid, languagedialectcode, typeid, value from "
					+ schemaName + ".memberannotationstringvaluerefset_s")) {
				assertTrue(resultSet.next(), "the member annotation row must be loaded");
				assertEquals("33333333-3333-3333-3333-333333333333", resultSet.getString(1));
				assertEquals("", resultSet.getString(2));
				assertEquals(1295447006L, resultSet.getLong(3));
				assertEquals("member note", resultSet.getString(4));
			}
		} finally {
			releaseDataManager.dropSchema(schemaName);
			FileUtils.deleteQuietly(dir);
		}
	}

	@Test
	void testFailedBinaryArchiveRestoreLeavesNoSchema() throws Exception {
		String schemaName = "rvf_binary_archive_restore_failure_test";
		String archiveName = schemaName + ".zip";
		ByteArrayOutputStream archive = new ByteArrayOutputStream();
		try (ZipOutputStream out = new ZipOutputStream(archive)) {
			out.putNextEntry(new ZipEntry(schemaName + "/concept_s.MYD"));
			out.write(new byte[1000]);
			out.closeEntry();
		}
		ResourceManager resourceManager = new ResourceManager(mysqlBinaryStorageConfig, cloudResourceLoader);
		resourceManager.writeResource(archiveName, new ByteArrayInputStream(archive.toByteArray()));
		File mysqlDataDir = Files.createTempDirectory("rvf-mysql-data").toFile();
		// MySQL runs in a container, so stand in for the schema folder it would create on the host.
		// A file in its place makes the extraction fail.
		Files.createFile(mysqlDataDir.toPath().resolve(schemaName));
		Object originalDataDir = ReflectionTestUtils.getField(releaseDataManager, "mysqlDataDir");
		ReflectionTestUtils.setField(releaseDataManager, "mysqlDataDir", mysqlDataDir.getAbsolutePath());
		try {
			assertFalse(releaseDataManager.restoreReleaseFromBinaryArchive(schemaName), "an archive that fails to extract must not be restored");
			assertFalse(releaseDataManager.isKnownRelease(schemaName), "the schema created for the restore must be forgotten");
			try (Connection connection = dataSource.getConnection();
				 ResultSet catalogs = connection.getMetaData().getCatalogs()) {
				while (catalogs.next()) {
					assertFalse(schemaName.equals(catalogs.getString(1)), "the schema created for the restore must be dropped");
				}
			}
		} finally {
			ReflectionTestUtils.setField(releaseDataManager, "mysqlDataDir", originalDataDir);
			resourceManager.deleteResource(archiveName);
			FileUtils.deleteQuietly(mysqlDataDir);
		}
	}
}
