import type { Availability, PieceId } from "@/domain/integrations/contract/define-integration";

const docs = "https://docs.github.com/en/";
const graph = `${docs}graphql/reference/`;
const tracking = `${docs}issues/tracking-your-work-with-issues/`;
const prs = `${docs}pull-requests/`;
const merges = `${prs}how-tos/merge-and-close-pull-requests/`;
const component = "https://primer.style/product/components/";
const react =
	"https://github.com/primer/react/blob/4dca8fd23d53c4b5686ac9302d999750942f2590/packages/react/src/";
export const sources = {
	primer:
		"https://github.com/primer/primitives/tree/4f2d11ba644b004bd463d0f0db61ce404d13d91c/src/tokens",
	branchName: `${component}branch-name/`,
	button: `${component}button/`,
	counter: `${component}counter-label/`,
	badge: `${component}label/`,
	progress: `${component}progress-bar/`,
	spinner: `${component}spinner/`,
	skeleton: `${component}skeleton-text/`,
	blank: `${component}blankslate/`,
	banner: `${component}banner/`,
	segmented: `${component}segmented-control/`,
	search: `${component}text-input/`,
	key: `${react}KeybindingHint/components/Chord.module.css`,
	topic: `${react}TopicTag/TopicTag.module.css`,
	link: `${component}link/`,
	time: "https://github.com/github/relative-time-element/tree/ad4f38dd0f071d6c117e2a4a2540d5c2677a2a38",
	files: `${docs}repositories/working-with-files/using-files/viewing-and-understanding-files`,
	path: `${docs}repositories/working-with-files/using-files/getting-permanent-links-to-files`,
	environment: `${docs}actions/how-tos/deploy/configure-and-manage-deployments/review-deployments`,
	brand: "https://brand.github.com/foundations/logo",
	icons: "https://primer.style/octicons/",
	state: "https://primer.style/product/components/state-label/",
	type: "https://primer.style/product/getting-started/foundations/typography/",
	timeline: "https://primer.style/product/components/timeline/",
	avatar: "https://primer.style/product/components/avatar/",
	pull: `${graph}pulls`,
	issue: `${graph}issues`,
	types: `${docs}rest/orgs/issue-types`,
	statuses: `${tracking}learning-about-issues/about-issue-statuses`,
	close: `${tracking}administering-issues/closing-an-issue`,
	dependencies: `${tracking}using-issues/creating-issue-dependencies`,
	sub: `${tracking}using-issues/adding-sub-issues`,
	label: `${docs}issues/using-labels-and-milestones-to-track-work/managing-labels`,
	stage: `${prs}how-tos/create-pull-requests/changing-the-stage-of-a-pull-request`,
	review: `${prs}reference/pull-request-reviews`,
	comment: `${prs}how-tos/review-pull-requests/commenting-on-a-pull-request`,
	diff: `${prs}how-tos/review-pull-requests/reviewing-proposed-changes-in-a-pull-request`,
	checks: `${prs}reference/status-checks`,
	run: `${graph}checks`,
	actions: `${docs}rest/actions/workflow-runs`,
	logs: `${docs}actions/how-tos/monitor-workflows/use-workflow-run-logs`,
	queue: `${merges}merging-a-pull-request-with-a-merge-queue`,
	auto: `${merges}automatically-merging-a-pull-request`,
	discussion: `${docs}discussions/managing-discussions-for-your-community/managing-discussions`,
	answer: `${graph}discussions`,
	release: `${docs}repositories/releasing-projects-on-github/managing-releases-in-a-repository`,
	deploy: `${graph}deployments`,
	projects: `${graph}projects`,
	refs: `${
		docs
	}get-started/writing-on-github/working-with-advanced-formatting/autolinked-references-and-urls`,
	writing: `${
		docs
	}get-started/writing-on-github/getting-started-with-writing-and-formatting-on-github/basic-writing-and-formatting-syntax`,
	repo: `${graph}repos`,
	branch: `${
		docs
	}repositories/configuring-branches-and-merges-in-your-repository/managing-branches-in-your-repository/deleting-and-restoring-branches-in-a-pull-request`,
	git: `${graph}git`,
	history: `${docs}repositories/viewing-activity-and-data-for-your-repository/understanding-connections-between-repositories`,
	annotation: `${docs}rest/guides/using-the-rest-api-to-interact-with-checks`,
	signature: `${
		docs
	}authentication/managing-commit-signature-verification/about-commit-signature-verification`,
	actors: `${graph}users`,
	teams: `${graph}teams`,
	events: `${docs}rest/using-the-rest-api/issue-event-types`,
	reactions: `${graph}reactions`,
	inbox: `${
		docs
	}subscriptions-and-notifications/how-tos/viewing-and-triaging-notifications/managing-notifications-from-your-inbox`,
	owners: `${
		docs
	}repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners`,
};
export function available(field: string): Availability {
	return { status: "available", field };
}
export function needed(field: string): Availability {
	return { status: "needed", field };
}
export const example = { status: "example" } satisfies Availability;
const brandIds = [
	"GH-01",
	"GH-02",
	"GH-03",
	"GH-04",
	"GH-05",
	"GH-06",
	"GH-07",
	"GH-08",
] satisfies PieceId[];
export function id(n: number): PieceId {
	return brandIds[n - 1] ?? `GH-${n}`;
}
