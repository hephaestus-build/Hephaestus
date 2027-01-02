import {
	getWorkflowTestReportOptions,
	listTestCasesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	deleteTestCase,
	planWorkflowTests,
	runWorkflowTests,
	saveTestCase,
	setTestCaseExpectation,
} from "@/api/sdk.gen";
import type {
	GetWorkflowTestReportData,
	RunTests,
	SetTestCaseExpectationData,
	TestRefusal,
	TestReport,
} from "@/api/types.gen";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";

/** One request for a report takes at most 64 test cases, so each page of the list has its own report. */
const PAGE_SIZE = 50;

export function testCasePages(workspaceSlug: string) {
	const initialPageParam = { path: { workspaceSlug }, query: { size: PAGE_SIZE } };
	return {
		...listTestCasesInfiniteOptions(initialPageParam),
		initialPageParam,
		getNextPageParam: nextCursorOf,
	};
}

export function testReportOptions(
	workspaceSlug: string,
	query: GetWorkflowTestReportData["query"],
) {
	return getWorkflowTestReportOptions({ path: { workspaceSlug }, query });
}

export async function estimateTests(workspaceSlug: string, requests: readonly RunTests[]) {
	const costs = [];
	for (const body of requests) {
		const { data } = await planWorkflowTests({ path: { workspaceSlug }, body, throwOnError: true });
		costs.push(data.costUsd);
	}
	return costs;
}

export async function startTests(workspaceSlug: string, requests: readonly RunTests[]) {
	const path = { workspaceSlug };
	const refused: TestRefusal[] = [];
	const items: TestReport["itemTests"] = [];
	for (const body of requests) {
		const { data } = await runWorkflowTests({ path, body, throwOnError: true });
		refused.push(...data.refused);
		items.push(...data.itemTests);
	}
	return { refused, items };
}

export async function saveTrialCase(
	workspaceSlug: string,
	itemUrl: string,
	practiceSlug: string,
	practiceVersionId: string,
) {
	await saveTestCase({
		path: { workspaceSlug },
		body: { trial: { itemUrl, practiceSlug, practiceVersionId } },
		throwOnError: true,
	});
}

export async function removeTrialCase(workspaceSlug: string, caseId: string) {
	await deleteTestCase({ path: { workspaceSlug, caseId }, throwOnError: true });
}

export async function changeExpectation(
	workspaceSlug: string,
	caseId: string,
	body: SetTestCaseExpectationData["body"],
) {
	const { data } = await setTestCaseExpectation({
		path: { workspaceSlug, caseId },
		body,
		throwOnError: true,
	});
	return data;
}
