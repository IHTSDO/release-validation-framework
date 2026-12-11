package org.ihtsdo.rvf.core.service.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.Semaphore;

/**
 * Re-enables MyISAM keys after a bulk load or copy, and repairs the table when MySQL
 * leaves the key file unusable.
 * <p>
 * MyISAM rebuilds every index when keys are enabled. Doing that for many tables at once
 * overflows the shared key cache, and the rebuild then fails with "Incorrect key file".
 * MySQL frequently reports that failure as a warning rather than an exception, so a caller
 * that only catches {@link SQLException} carries on with a broken table and the error only
 * surfaces later when an assertion queries it. All callers share one semaphore so that file
 * loads and table copies running at the same time are throttled together.
 */
public final class MyIsamIndexHelper {

	private static final Logger LOGGER = LoggerFactory.getLogger(MyIsamIndexHelper.class);
	private static final int MAX_CONCURRENT_INDEX_REBUILDS = 2;
	private static final Semaphore INDEX_REBUILDS = new Semaphore(MAX_CONCURRENT_INDEX_REBUILDS, true);
	private static final String INCORRECT_KEY_FILE = "Incorrect key file";
	private static final String MARKED_AS_CRASHED = "is marked as crashed";

	private MyIsamIndexHelper() {
	}

	/**
	 * Runs {@code ALTER TABLE <tableName> ENABLE KEYS} and repairs the table if the key file
	 * was left unusable, whether MySQL reported that as an exception or as a warning.
	 *
	 * @throws SQLException if enabling keys fails for another reason, or the repair does not succeed
	 * @throws InterruptedException if interrupted while waiting for a rebuild slot
	 */
	public static void enableKeys(Statement statement, String tableName) throws SQLException, InterruptedException {
		try {
			INDEX_REBUILDS.acquire();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw e;
		}
		try {
			statement.clearWarnings();
			statement.execute("ALTER TABLE " + tableName + " ENABLE KEYS");
			if (isIncorrectKeyFile(statement.getWarnings())) {
				LOGGER.warn("Key file for {} was left unusable after enabling keys. Repairing the table.", tableName);
				repairTable(statement, tableName);
			}
		} catch (SQLException e) {
			if (!isIncorrectKeyFile(e)) {
				throw e;
			}
			LOGGER.warn("Key file for {} could not be rebuilt ({}). Repairing the table.", tableName, e.getMessage());
			repairTable(statement, tableName);
		} finally {
			INDEX_REBUILDS.release();
		}
	}

	/**
	 * Makes a table whose data and key files were copied in from a binary archive usable with
	 * the table definition the schema was created with.
	 * <p>
	 * The key file records the indexes the table had when the archive was made. When the
	 * table definition has gained or lost an index since then, MySQL refuses to open the table
	 * with "Incorrect key file", and a plain {@code REPAIR TABLE} cannot help because it trusts
	 * the key file header. {@code REPAIR TABLE ... USE_FRM} instead recreates the key file from
	 * the data dictionary and rebuilds every index from the data file, which is safe as long as
	 * the columns are unchanged.
	 *
	 * @return {@code true} if the key file had to be rebuilt, {@code false} if the table opened as it was
	 * @throws SQLException if the table cannot be opened for another reason, or the rebuild does not succeed
	 * @throws InterruptedException if interrupted while waiting for a rebuild slot
	 */
	public static boolean rebuildKeyFileIfIncompatible(Statement statement, String tableName) throws SQLException, InterruptedException {
		try (ResultSet ignored = statement.executeQuery("SELECT 1 FROM " + tableName + " LIMIT 1")) {
			return false;
		} catch (SQLException e) {
			// An archive made while a table was open holds files that MySQL reports as crashed
			if (!isIncorrectKeyFile(e) && !hasMessage(e, MARKED_AS_CRASHED)) {
				throw e;
			}
			LOGGER.warn("Key file for {} cannot be used with the table definition ({}). Rebuilding it from the definition.", tableName, e.getMessage());
		}
		try {
			INDEX_REBUILDS.acquire();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw e;
		}
		try {
			repairTable(statement, tableName, " USE_FRM");
			return true;
		} finally {
			INDEX_REBUILDS.release();
		}
	}

	private static void repairTable(Statement statement, String tableName) throws SQLException {
		repairTable(statement, tableName, "");
	}

	private static void repairTable(Statement statement, String tableName, String option) throws SQLException {
		try (ResultSet result = statement.executeQuery("REPAIR TABLE " + tableName + option)) {
			String status = null;
			while (result.next()) {
				status = result.getString("Msg_text");
			}
			if (!"OK".equalsIgnoreCase(status)) {
				throw new SQLException("REPAIR TABLE " + tableName + option + " failed: " + status);
			}
		}
	}

	private static boolean isIncorrectKeyFile(SQLException exception) {
		return hasMessage(exception, INCORRECT_KEY_FILE);
	}

	private static boolean hasMessage(SQLException exception, String text) {
		while (exception != null) {
			String message = exception.getMessage();
			if (message != null && message.contains(text)) {
				return true;
			}
			exception = exception.getNextException();
		}
		return false;
	}
}
