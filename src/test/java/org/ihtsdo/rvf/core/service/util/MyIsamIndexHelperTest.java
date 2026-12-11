package org.ihtsdo.rvf.core.service.util;

import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MyIsamIndexHelperTest {

	private static final String OPEN_TABLE = "SELECT 1 FROM concept_f LIMIT 1";
	private static final String REPAIR_FROM_DEFINITION = "REPAIR TABLE concept_f USE_FRM";

	@Test
	void leavesTableAloneWhenItOpens() throws Exception {
		Statement statement = mock(Statement.class);
		when(statement.executeQuery(OPEN_TABLE)).thenReturn(mock(ResultSet.class));

		assertFalse(MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, "concept_f"));
		verify(statement, never()).executeQuery(REPAIR_FROM_DEFINITION);
	}

	@Test
	void rebuildsKeyFileFromDefinitionWhenKeyFileDoesNotMatch() throws Exception {
		Statement statement = mock(Statement.class);
		when(statement.executeQuery(OPEN_TABLE)).thenThrow(new SQLException("Incorrect key file for table 'concept_f'; try to repair it"));
		ResultSet repairResult = repairResult("Number of rows changed from 0 to 10", "OK");
		when(statement.executeQuery(REPAIR_FROM_DEFINITION)).thenReturn(repairResult);

		assertTrue(MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, "concept_f"));
	}

	@Test
	void rebuildsKeyFileWhenTableIsMarkedAsCrashed() throws Exception {
		Statement statement = mock(Statement.class);
		when(statement.executeQuery(OPEN_TABLE)).thenThrow(new SQLException("Table './rvf_x/concept_f' is marked as crashed and should be repaired"));
		ResultSet repairResult = repairResult("OK");
		when(statement.executeQuery(REPAIR_FROM_DEFINITION)).thenReturn(repairResult);

		assertTrue(MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, "concept_f"));
	}

	@Test
	void failsWhenRebuildDoesNotSucceed() throws Exception {
		Statement statement = mock(Statement.class);
		when(statement.executeQuery(OPEN_TABLE)).thenThrow(new SQLException("Incorrect key file for table 'concept_f'; try to repair it"));
		ResultSet repairResult = repairResult("Operation failed");
		when(statement.executeQuery(REPAIR_FROM_DEFINITION)).thenReturn(repairResult);

		assertThrows(SQLException.class, () -> MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, "concept_f"));
	}

	@Test
	void doesNotRepairOnOtherErrors() throws Exception {
		Statement statement = mock(Statement.class);
		when(statement.executeQuery(OPEN_TABLE)).thenThrow(new SQLException("Table 'concept_f' doesn't exist"));

		assertThrows(SQLException.class, () -> MyIsamIndexHelper.rebuildKeyFileIfIncompatible(statement, "concept_f"));
		verify(statement, never()).executeQuery(REPAIR_FROM_DEFINITION);
	}

	private static ResultSet repairResult(String... messages) throws SQLException {
		ResultSet resultSet = mock(ResultSet.class);
		Boolean[] more = new Boolean[messages.length];
		for (int i = 0; i < messages.length; i++) {
			more[i] = i < messages.length - 1;
		}
		when(resultSet.next()).thenReturn(true, more);
		String[] rest = new String[messages.length - 1];
		System.arraycopy(messages, 1, rest, 0, rest.length);
		when(resultSet.getString("Msg_text")).thenReturn(messages[0], rest);
		return resultSet;
	}
}
