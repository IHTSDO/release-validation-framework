package org.ihtsdo.rvf.core.service;

import org.ihtsdo.rvf.core.data.model.Assertion;
import org.ihtsdo.rvf.core.data.model.TestRunItem;
import org.ihtsdo.rvf.core.service.config.MysqlExecutionConfig;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MysqlValidationServiceBatchingTest {

	private static final int BATCH_SIZE = 10;

	private final AssertionExecutionService executionService = mock(AssertionExecutionService.class);
	private final MysqlValidationService service = new MysqlValidationService(mock(AssertionService.class), executionService,
			BATCH_SIZE, mock(ValidationReportService.class), null, null, null, null);

	MysqlValidationServiceBatchingTest() {
		when(executionService.executeAssertions(anyCollection(), any())).thenAnswer(invocation -> {
			Collection<Assertion> work = invocation.getArgument(0);
			return work.stream().map(assertion -> {
				TestRunItem item = new TestRunItem();
				item.setAssertionUuid(assertion.getUuid());
				return item;
			}).toList();
		});
	}

	@Test
	void everyAssertionNotExcludedIsRun() throws Exception {
		List<Assertion> assertions = assertions(87);
		MysqlExecutionConfig config = new MysqlExecutionConfig(1L);
		config.setAssertionExclusionList(List.of(assertions.get(3).getUuid().toString(), assertions.get(50).getUuid().toString()));

		Set<UUID> ran = ranUuids(service.executeAssertionsConcurrently(config, assertions, BATCH_SIZE, "storage"));

		assertEquals(85, ran.size());
		assertFalse(ran.contains(assertions.get(3).getUuid()));
		assertFalse(ran.contains(assertions.get(50).getUuid()));
	}

	@Test
	void aLastPartialBatchIsRunWithoutAnExclusionList() throws Exception {
		List<Assertion> assertions = assertions(87);
		Set<UUID> ran = ranUuids(service.executeAssertionsConcurrently(new MysqlExecutionConfig(1L), assertions, BATCH_SIZE, "storage"));
		assertEquals(87, ran.size());
	}

	@Test
	void excludingEveryAssertionRunsNothing() throws Exception {
		List<Assertion> assertions = assertions(5);
		MysqlExecutionConfig config = new MysqlExecutionConfig(1L);
		config.setAssertionExclusionList(assertions.stream().map(a -> a.getUuid().toString()).toList());
		assertEquals(0, service.executeAssertionsConcurrently(config, assertions, BATCH_SIZE, "storage").size());
	}

	private static List<Assertion> assertions(int count) {
		return IntStream.range(0, count).mapToObj(i -> {
			Assertion assertion = new Assertion();
			assertion.setUuid(UUID.randomUUID());
			return assertion;
		}).toList();
	}

	private static Set<UUID> ranUuids(List<TestRunItem> items) {
		return items.stream().map(TestRunItem::getAssertionUuid).collect(Collectors.toSet());
	}
}
