package org.ihtsdo.rvf.core.service;

import com.google.gson.Gson;
import org.ihtsdo.rvf.core.data.model.ValidationReport;
import org.ihtsdo.rvf.core.service.ValidationReportService.State;
import org.ihtsdo.rvf.core.service.config.ValidationRunConfig;
import org.ihtsdo.rvf.core.service.pojo.ValidationStatusReport;
import org.ihtsdo.rvf.core.service.structure.validation.StructuralTestRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ValidationRunnerTest {

	@Mock
	private StructuralTestRunner structuralTestRunner;
	@Mock
	private ValidationReportService reportService;
	@Mock
	private ReleaseAcquisitionService releaseAcquisitionService;
	@Mock
	private DroolsRulesValidationService droolsValidationService;
	@Mock
	private SqlAssertionValidationService sqlAssertionValidationService;
	@Mock
	private MRCMValidationService mrcmValidationService;
	@Mock
	private TraceabilityComparisonService traceabilityComparisonService;

	@InjectMocks
	private ValidationRunner runner;

	@Test
	void recordsTheTimeTakenByEachValidationStep(@TempDir Path tempDir) throws Exception {
		File prospective = Files.createFile(tempDir.resolve("release.zip")).toFile();
		ValidationRunConfig config = new ValidationRunConfig();
		config.setRunId(1L);
		config.setStorageLocation("test/1");
		config.setGroupsList(List.of("int-authoring"));
		config.setEnableDrools(true);
		config.setEnableMRCMValidation(true);
		config.setEnableTraceabilityValidation(true);
		config.setLocalProspectiveFile(prospective);

		when(structuralTestRunner.getStructureTestReportFullPath()).thenReturn(tempDir.resolve("structure.txt").toString());
		when(sqlAssertionValidationService.runRF2Validations(eq(config), any())).thenAnswer(invocation -> invocation.getArgument(1));
		when(droolsValidationService.runDroolsAssertions(eq(config), any())).thenAnswer(invocation -> invocation.getArgument(1));
		when(mrcmValidationService.runMRCMAssertionTests(any(), eq(config))).thenAnswer(invocation -> invocation.getArgument(0));

		runner.run(config);

		ArgumentCaptor<ValidationStatusReport> written = ArgumentCaptor.forClass(ValidationStatusReport.class);
		verify(reportService).writeResults(written.capture(), eq(State.COMPLETE), eq("test/1"));
		ValidationReport report = written.getValue().getResultReport();
		Map<String, Long> stepTimes = report.getStepTimeTakenInSeconds();

		assertEquals(List.of("SQL", "ARCHIVE_STRUCTURAL", "MRCM", "TRACEABILITY", "DROOL_RULES"), List.copyOf(stepTimes.keySet()));
		long slowestStep = stepTimes.values().stream().mapToLong(Long::longValue).max().orElseThrow();
		assertTrue(stepTimes.values().stream().allMatch(seconds -> seconds >= 0), stepTimes::toString);
		assertTrue(report.getTimeTakenInSeconds() >= slowestStep, "whole run is at least its slowest step");
		assertTrue(new Gson().toJson(report).contains("\"stepTimeTakenInSeconds\":{\"SQL\":"), new Gson().toJson(report));
	}
}
