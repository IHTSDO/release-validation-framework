package org.ihtsdo.rvf.core.service;

import jakarta.jms.JMSException;
import org.apache.commons.codec.DecoderException;
import org.apache.commons.io.FileUtils;
import org.ihtsdo.otf.jms.MessagingHelper;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.ihtsdo.rvf.core.data.model.TestRunItem;
import org.ihtsdo.rvf.core.data.model.TestType;
import org.ihtsdo.rvf.core.data.model.ValidationReport;
import org.ihtsdo.rvf.core.service.ValidationReportService.State;
import org.ihtsdo.rvf.core.service.config.ValidationRunConfig;
import org.ihtsdo.rvf.core.service.pojo.ValidationStatusReport;
import org.ihtsdo.rvf.core.service.pojo.ValidationStatusResponse;
import org.ihtsdo.rvf.core.service.structure.validation.StructuralTestRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@Service
public class ValidationRunner {

	public static final List<String> EMPTY_TEST_ASSERTION_GROUPS = Collections.singletonList("empty-test");

	@Autowired
	private StructuralTestRunner structuralTestRunner;
	
	@Autowired
	private ValidationReportService reportService;
	
	@Autowired
	private ReleaseAcquisitionService releaseAcquisitionService;
	
	@Autowired 
	private DroolsRulesValidationService droolsValidationService;
	
	@Autowired
	private SqlAssertionValidationService sqlAssertionValidationService;

	@Autowired
	private MRCMValidationService mrcmValidationService;

	@Autowired
	private TraceabilityComparisonService traceabilityComparisonService;

	@Autowired
	private MessagingHelper messagingHelper;

	private static final String MSG_VALIDATIONS_RUN = "Validations executed. Failures count: ";
	private static final String MSG_VALIDATIONS_DISABLED = "Validations are disabled.";

	private final Logger logger = LoggerFactory.getLogger(ValidationRunner.class);

	public void run(ValidationRunConfig validationConfig) {
		try {
			runValidations(validationConfig);
		} catch (final Exception t) {
			StringWriter errors = new StringWriter();
			t.printStackTrace(new PrintWriter(errors));
			String failureMsg = "System Failure: " + t.getMessage() + " : " + errors;
			ValidationStatusReport statusReport = new ValidationStatusReport(validationConfig);
			statusReport.addFailureMessage(failureMsg);
			logger.error("Exception thrown, writing as result",t);
			try {
				updateRvfState(validationConfig, State.FAILED);
				reportService.writeResults(statusReport, State.FAILED, validationConfig.getStorageLocation());
			} catch (final Exception e) {
				throw new IllegalStateException("Failed to record failure (which was: " + failureMsg + ")", e);
			}
		}
	}
	
	private void runValidations(ValidationRunConfig validationConfig) throws Exception {
		try {
			// Prepare to run validations
			Calendar startTime = Calendar.getInstance();
			releaseAcquisitionService.downloadProspectiveFiles(validationConfig);
			releaseAcquisitionService.downloadPreviousRelease(validationConfig);
			releaseAcquisitionService.downloadDependencyReleases(validationConfig);

			if (validationConfig.getLocalProspectiveFile() == null) {
				reportService.writeState(State.FAILED, validationConfig.getStorageLocation());
				String errorMsg = "Prospective file can't be null " + validationConfig.getLocalProspectiveFile();
				reportService.writeProgress(errorMsg, validationConfig.getStorageLocation());
				logger.error(errorMsg);
			}
			ValidationReport report = new ValidationReport();
			report.setExecutionId(validationConfig.getRunId());
			report.setReportUrl(validationConfig.getUrl());
			ValidationStatusReport statusReport = new ValidationStatusReport(validationConfig);
			statusReport.setResultReport(report);

			if (!EMPTY_TEST_ASSERTION_GROUPS.equals(validationConfig.getGroupsList())) {
				// Actually run validations
				doRunValidations(validationConfig, statusReport);
			}

			// Update reports and status after validations run
			report.sortAssertionLists();
			final Calendar endTime = Calendar.getInstance();
			final long timeTaken = (endTime.getTimeInMillis() - startTime.getTimeInMillis()) / 1000;
			logger.info("Finished execution with runId : {} in {}s, by step: {}", validationConfig.getRunId(), timeTaken, report.getStepTimeTakenInSeconds());
			statusReport.setStartTime(startTime.getTime());
			statusReport.setEndTime(endTime.getTime());
			report.setTimeTakenInSeconds(timeTaken);
			State state = statusReport.getFailureMessages().isEmpty() ? State.COMPLETE : State.FAILED;
			updateRvfState(validationConfig, state);
			updateExecutionSummary(statusReport, validationConfig);

			reportService.writeResults(statusReport, state, validationConfig.getStorageLocation());
		} finally {
			// Clean up release package file
			if (validationConfig.getLocalProspectiveFile() != null) {
				FileUtils.deleteQuietly(validationConfig.getLocalProspectiveFile());
			}
			if (validationConfig.getLocalManifestFile() != null) {
				FileUtils.deleteQuietly(validationConfig.getLocalManifestFile());
			}
			if (validationConfig.getLocalReleaseFiles() != null) {
				validationConfig.getLocalReleaseFiles().forEach(FileUtils::deleteQuietly);
			}
		}
	}

	private void doRunValidations(ValidationRunConfig validationConfig, ValidationStatusReport statusReport) throws Exception {
		Map<TestType, Long> stepTimes = new ConcurrentHashMap<>();
		long structureStart = System.currentTimeMillis();
		runRF2StructureTests(validationConfig, statusReport);
		recordStepTime(stepTimes, TestType.ARCHIVE_STRUCTURAL, structureStart, validationConfig);

		Map<String, Future<ValidationStatusReport>> taskMap = new HashMap<>();
		try (ExecutorService executorService = Executors.newFixedThreadPool(5)) {
			StringBuilder statusMessages = new StringBuilder();

			if (!CollectionUtils.isEmpty(validationConfig.getGroupsList())) {
				statusMessages.append("RVF assertions validation started");
				reportService.writeProgress(statusMessages.toString(), validationConfig.getStorageLocation());
				ValidationStatusReport sqlValidationStatusReport = new ValidationStatusReport(validationConfig);
				sqlValidationStatusReport.setResultReport(new ValidationReport());
				taskMap.put("SQL Assertions", submitTimed(executorService, TestType.SQL, stepTimes, validationConfig,
						() -> sqlAssertionValidationService.runRF2Validations(validationConfig, sqlValidationStatusReport)));
			}

			if (validationConfig.isEnableDrools()) {
				statusMessages.append(statusMessages.isEmpty() ? "" : "\n").append("Drools rules validation started");
				reportService.writeProgress(statusMessages.toString(), validationConfig.getStorageLocation());
				ValidationStatusReport droolsValidationStatusReport = new ValidationStatusReport(validationConfig);
				droolsValidationStatusReport.setResultReport(new ValidationReport());
				taskMap.put("Drools Assertions", submitTimed(executorService, TestType.DROOL_RULES, stepTimes, validationConfig,
						() -> droolsValidationService.runDroolsAssertions(validationConfig, droolsValidationStatusReport)));
			}

			if (validationConfig.isEnableMRCMValidation()) {
				statusMessages.append(statusMessages.isEmpty() ? "" : "\n").append("MRCM validation started");
				reportService.writeProgress(statusMessages.toString(), validationConfig.getStorageLocation());
				ValidationStatusReport mrcmValidationStatusReport = new ValidationStatusReport(validationConfig);
				mrcmValidationStatusReport.setResultReport(new ValidationReport());
				taskMap.put("MRCM Validation", submitTimed(executorService, TestType.MRCM, stepTimes, validationConfig,
						() -> mrcmValidationService.runMRCMAssertionTests(mrcmValidationStatusReport, validationConfig)));
			}

			if (validationConfig.isEnableTraceabilityValidation()) {
				statusMessages.append(statusMessages.isEmpty() ? "" : "\n").append("Traceability comparison validation started");
				reportService.writeProgress(statusMessages.toString(), validationConfig.getStorageLocation());
				ValidationStatusReport traceabilityComparisonReport = new ValidationStatusReport(validationConfig);
				traceabilityComparisonReport.setResultReport(new ValidationReport());
				taskMap.put("Traceability Comparison", submitTimed(executorService, TestType.TRACEABILITY, stepTimes, validationConfig, () -> {
					traceabilityComparisonService.runTraceabilityComparison(traceabilityComparisonReport, validationConfig);
					return traceabilityComparisonReport;
				}));
			}

			for (Map.Entry<String, Future<ValidationStatusReport>> entry : taskMap.entrySet()) {
				mergeValidationStatusReports(statusReport, entry.getValue().get());
			}
			statusReport.getResultReport().setStepTimeTakenInSeconds(stepTimes);
		}
	}

	private Future<ValidationStatusReport> submitTimed(ExecutorService executorService, TestType step, Map<TestType, Long> stepTimes,
			ValidationRunConfig validationConfig, Callable<ValidationStatusReport> task) {
		return executorService.submit(() -> {
			long start = System.currentTimeMillis();
			try {
				return task.call();
			} finally {
				recordStepTime(stepTimes, step, start, validationConfig);
			}
		});
	}

	private void recordStepTime(Map<TestType, Long> stepTimes, TestType step, long start, ValidationRunConfig validationConfig) {
		long seconds = (System.currentTimeMillis() - start) / 1000;
		stepTimes.put(step, seconds);
		logger.info("{} finished in {}s for runId {}", step, seconds, validationConfig.getRunId());
	}

	private void updateRvfState(final ValidationRunConfig config, final State state) throws JMSException {
		final String responseQueue = config.getResponseQueue();
		if (responseQueue != null) {
			logger.info("Updating RVF state to {}: {}", state, responseQueue);
			messagingHelper.send(responseQueue, new ValidationStatusResponse(config, state));
		}
	}

	private void mergeValidationStatusReports(ValidationStatusReport mainValidationReport, ValidationStatusReport validationTaskReport) {
		ValidationReport mainResult = mainValidationReport.getResultReport();
		ValidationReport taskResult = validationTaskReport.getResultReport();

		mainResult.getAssertionsFailed().addAll(taskResult.getAssertionsFailed());
		mainResult.getAssertionsWarning().addAll(taskResult.getAssertionsWarning());
		mainResult.getAssertionsSkipped().addAll(taskResult.getAssertionsSkipped());
		mainResult.getAssertionsPassed().addAll(taskResult.getAssertionsPassed());

		// Only the SQL-assertion phase records which assertion packs it executed. Phases that
		// recorded different packs would make the report's provenance a guess.
		if (!taskResult.getAssertionPacks().isEmpty()) {
			if (!mainResult.getAssertionPacks().isEmpty()
					&& !mainResult.getAssertionPacks().equals(taskResult.getAssertionPacks())) {
				throw new IllegalStateException("Validation phases reported different assertion packs: "
						+ mainResult.getAssertionPacks() + " and " + taskResult.getAssertionPacks());
			}
			mainResult.setAssertionPacks(List.copyOf(taskResult.getAssertionPacks()));
		}

		mainResult.setTotalTestsRun(mainResult.getTotalTestsRun() + taskResult.getTotalTestsRun());
		mainResult.setTotalFailures(mainResult.getTotalFailures() + taskResult.getTotalFailures());
		mainResult.setTotalWarnings(mainResult.getTotalWarnings() + taskResult.getTotalWarnings());
		mainResult.setTotalTestsIncomplete(mainResult.getTotalTestsIncomplete() + taskResult.getTotalTestsIncomplete());
		mainResult.setTotalSkips(mainResult.getTotalSkips() + taskResult.getTotalSkips());

		mainValidationReport.getFailureMessages().addAll(validationTaskReport.getFailureMessages());
		mainValidationReport.getRf2FilesLoaded().addAll(validationTaskReport.getRf2FilesLoaded());
		mainValidationReport.setTotalRF2FilesLoaded(mainValidationReport.getTotalRF2FilesLoaded());

		mainValidationReport.getReportSummary().putAll(validationTaskReport.getReportSummary());
		
	}
	
	private void runRF2StructureTests(ValidationRunConfig validationConfig, ValidationStatusReport statusReport) throws NoSuchAlgorithmException, IOException, DecoderException, BusinessServiceException {
		logger.info("Started execution with runId {}", validationConfig.getRunId());
		// load the filename
		String structureTestStartMsg = "Start structure testing for release file:" + validationConfig.getTestFileName();
		logger.info(structureTestStartMsg);
		String reportStorage = validationConfig.getStorageLocation();
		reportService.writeProgress(structureTestStartMsg, reportStorage);
		reportService.writeState(State.RUNNING, reportStorage);
		File localPrevousReleaseFile = validationConfig.getLocalReleaseFiles() != null ? validationConfig.getLocalReleaseFiles().stream().filter(file -> file.getName().equals(validationConfig.getPreviousRelease())).findFirst().orElse(null) : null;
		boolean isFailed = structuralTestRunner.verifyZipFileStructure(statusReport.getResultReport(),
																		validationConfig.getLocalProspectiveFile(),
																		localPrevousReleaseFile,
																		validationConfig.getRunId(),
																		validationConfig.isRf2DeltaOnly(),
																		validationConfig.getLocalManifestFile(),
																		validationConfig.isWriteSuccess(),
																		validationConfig.getUrl(),
																		validationConfig.getStorageLocation(),
																		validationConfig.getFailureExportMax());
		
		reportService.putFileIntoS3(reportStorage, new File(structuralTestRunner.getStructureTestReportFullPath()));
		if (isFailed) {
			reportService.writeResults(statusReport, State.FAILED, reportStorage);
		}
	}

	private void updateExecutionSummary(ValidationStatusReport statusReport, ValidationRunConfig validationRunConfig) {
		List<TestRunItem> failures = statusReport.getResultReport().getAssertionsFailed();
		Map<TestType, Integer> testTypeFailuresCount = new EnumMap<>(TestType.class);
		testTypeFailuresCount.put(TestType.ARCHIVE_STRUCTURAL, 0);
		testTypeFailuresCount.put(TestType.SQL, !CollectionUtils.isEmpty(validationRunConfig.getGroupsList()) ? 0 : -1);
		testTypeFailuresCount.put(TestType.DROOL_RULES, validationRunConfig.isEnableDrools() ? 0 : -1);
		testTypeFailuresCount.put(TestType.MRCM, validationRunConfig.isEnableMRCMValidation() ? 0 : -1);
		testTypeFailuresCount.put(TestType.TRACEABILITY, validationRunConfig.isEnableTraceabilityValidation() ? 0 : -1);
		for (TestRunItem failure : failures) {
			TestType testType = failure.getTestType();
			testTypeFailuresCount.put(testType, testTypeFailuresCount.get(testType)+1);
		}
		for (Map.Entry<TestType, Integer> entry : testTypeFailuresCount.entrySet()) {
			if(statusReport.getReportSummary().get(entry.getKey().name()) == null) {
				Integer failuresCount = entry.getValue();
				statusReport.getReportSummary().put(entry.getKey().name(), failuresCount >= 0 ? MSG_VALIDATIONS_RUN + failuresCount : MSG_VALIDATIONS_DISABLED);
			}
		}
	}
}
