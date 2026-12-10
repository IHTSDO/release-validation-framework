package org.ihtsdo.rvf.core.data.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ValidationReport {

	private Long executionId;
	private long timeTakenInSeconds;
	private final Map<String, Long> stepTimeTakenInSeconds;
	private String reportUrl;
	private int totalTestsRun;
	private int totalSkips;
	private int totalWarnings;
	private int totalFailures;
	private int totalTestsIncomplete;
	private final List<TestRunItem> assertionsFailed;
	private final List<TestRunItem> assertionsWarning;
	private final List<TestRunItem> assertionsSkipped;
	private final List<TestRunItem> assertionsPassed;

	/**
	 * The assertion packs that produced this report: name, version, digest, the assertion
	 * corpus commit it was published from, and assertion count of each. Recorded by the DuckDB
	 * engine from the store it executed; empty on the MySQL engine.
	 */
	private List<AssertionPackRecord> assertionPacks = new ArrayList<>();

	/** One assertion pack's identity, as a report records it. */
	public record AssertionPackRecord(String name, String version, String digest, String corpusRef,
			int assertions) {
	}

	public ValidationReport() {
		assertionsFailed = new ArrayList<>();
		assertionsWarning = new ArrayList<>();
		assertionsSkipped = new ArrayList<>();
		assertionsPassed = new ArrayList<>();
		stepTimeTakenInSeconds = new LinkedHashMap<>();
		totalTestsRun = 0;
		totalSkips = 0;
		totalWarnings = 0;
		totalFailures = 0;
		totalTestsIncomplete = 0;
	}

	public Long getExecutionId() {
		return executionId;
	}

	public void setExecutionId(Long executionId) {
		this.executionId = executionId;
	}

	public long getTimeTakenInSeconds() {
		return timeTakenInSeconds;
	}

	public String getReportUrl() {
		return reportUrl;
	}

	public void setReportUrl(String reportUrl) {
		this.reportUrl = reportUrl;
	}

	public List<AssertionPackRecord> getAssertionPacks() {
		return assertionPacks;
	}

	public void setAssertionPacks(List<AssertionPackRecord> assertionPacks) {
		this.assertionPacks = assertionPacks == null ? new ArrayList<>() : assertionPacks;
	}

	public int getTotalTestsRun() {
		return totalTestsRun;
	}

	public int getTotalSkips() {
		return totalSkips;
	}

	public int getTotalFailures() {
		return totalFailures;
	}

	public int getTotalTestsIncomplete() {
		return totalTestsIncomplete;
	}

	public int getTotalWarnings() {
		return totalWarnings;
	}

	public List<TestRunItem> getAssertionsSkipped() {
		return assertionsSkipped;
	}

	public void setAssertionsSkipped(List<TestRunItem> assertionsSkipped) {
		this.assertionsSkipped.clear();
		if (assertionsSkipped != null) {
			this.assertionsSkipped.addAll(assertionsSkipped);
		}
	}

	public List<TestRunItem> getAssertionsFailed() {
		return assertionsFailed;
	}

	public void setAssertionsFailed(List<TestRunItem> assertionsFailed) {
		this.assertionsFailed.clear();
		if (assertionsFailed != null) {
			this.assertionsFailed.addAll(assertionsFailed);
		}
	}

	public List<TestRunItem> getAssertionsPassed() {
		return assertionsPassed;
	}

	public void setAssertionsPassed(List<TestRunItem> assertionsPassed) {
		this.assertionsPassed.clear();
		if (assertionsPassed != null) {
			this.assertionsPassed.addAll(assertionsPassed);
		}
	}

	public List<TestRunItem> getAssertionsWarning() {
		return assertionsWarning;
	}

	public void setAssertionsWarning(List<TestRunItem> assertionsWarning) {
		this.assertionsWarning.clear();
		if (assertionsWarning != null) {
			this.assertionsWarning.addAll(assertionsWarning);
		}
	}

	public void setTotalTestsRun(int totalTestsRun) {
		this.totalTestsRun = totalTestsRun;
	}

	public void setTotalSkips(int totalSkips) {
		this.totalSkips = totalSkips;
	}

	public void setTotalWarnings(int totalWarnings) {
		this.totalWarnings = totalWarnings;
	}

	public void setTotalFailures(int totalFailures) {
		this.totalFailures = totalFailures;
	}

	public void setTotalTestsIncomplete(int totalTestsIncomplete) {
		this.totalTestsIncomplete = totalTestsIncomplete;
	}

	public void addSkippedAssertions(List<TestRunItem> skippedItems){
		if (hasItems(skippedItems)) {
			assertionsSkipped.addAll(skippedItems);
			int noOfItems = skippedItems.size();
			totalSkips += noOfItems;
			totalTestsRun += noOfItems;
		}
	}

	public void addWarningAssertions(List<TestRunItem> warningItems){
		if (hasItems(warningItems)) {
			assertionsWarning.addAll(warningItems);
			int noOfItems = warningItems.size();
			totalWarnings += noOfItems;
			totalTestsRun += noOfItems;
		}
	}

	public void addFailedAssertions(List<TestRunItem> failedItems){
		if (hasItems(failedItems)) {
			assertionsFailed.addAll(failedItems);
			int noOfItems = failedItems.size();
			totalFailures += noOfItems;
			totalTestsRun += noOfItems;
		}
	}

	public void addIncompleteAssesrtions(List<TestRunItem> incompleteItems) {
		if (hasItems(incompleteItems)) {
			int noOfItems = incompleteItems.size();
			totalTestsIncomplete += noOfItems;
		}
	}

	public void addPassedAssertions(List<TestRunItem> passedItems){
		if (hasItems(passedItems)) {
			assertionsPassed.addAll(passedItems);
			int noOfItems = passedItems.size();
			totalTestsRun += noOfItems;
		}
	}

	public void setTimeTakenInSeconds(long timeTakenInSeconds) {
		this.timeTakenInSeconds = timeTakenInSeconds;
	}

	public void addTimeTaken(long seconds){
		timeTakenInSeconds += seconds;
	}

	public Map<String, Long> getStepTimeTakenInSeconds() {
		return stepTimeTakenInSeconds;
	}

	// Keyed by name(), as testType and reportSummary are: Gson writes enum map keys with toString(), which is camelCase.
	public void setStepTimeTakenInSeconds(Map<TestType, Long> stepTimes) {
		stepTimeTakenInSeconds.clear();
		stepTimes.entrySet().stream()
				.sorted(Map.Entry.comparingByKey())
				.forEach(entry -> stepTimeTakenInSeconds.put(entry.getKey().name(), entry.getValue()));
	}
	
	public void sortAssertionLists() {
		Collections.sort(assertionsFailed);
		Collections.sort(assertionsWarning);
		Collections.sort(assertionsSkipped);
		Collections.sort(assertionsPassed);
	}

	private boolean hasItems(List<TestRunItem> items) {
		return ((items != null) && (!items.isEmpty()));
	}
}
