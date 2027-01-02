import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure } from "./check-story-states.ts";

const COMPONENTS = "webapp/src/components";
const EXTENSION_COMPONENTS = "extension/src/components";

async function tree(files: Record<string, string>): Promise<string> {
	const root = await mkdtemp(path.join(tmpdir(), "story-states-"));
	await mkdir(path.join(root, EXTENSION_COMPONENTS), { recursive: true });
	for (const [file, source] of Object.entries(files)) {
		await mkdir(path.dirname(path.join(root, file)), { recursive: true });
		await writeFile(path.join(root, file), source);
	}
	return root;
}

const PANEL_STATE = `
export type PanelState =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void }
	| { status: "empty" }
	| { status: "ready" };
`;
const PANEL = `
import type { PanelState } from "@/lib/panel-state";
export function Panel({ state }: { state: PanelState }) { return null; }
`;

const missingOf = async (files: Record<string, string>) => {
	const root = await tree({ "webapp/src/lib/panel-state.ts": PANEL_STATE, ...files });
	try {
		const { missing } = await measure(root);
		return Object.fromEntries(missing);
	} finally {
		await rm(root, { recursive: true, force: true });
	}
};

await test("a state read through an imported type needs a story for each state", async () => {
	assert.deepEqual(await missingOf({ [`${COMPONENTS}/Panel.tsx`]: PANEL }), {
		[`${COMPONENTS}/Panel.tsx`]: ["loading", "error", "empty"],
	});
});

await test("a component in an area needs a story for each state", async () => {
	const file = "webapp/src/modules/accounts/account/settings/Panel.tsx";
	assert.deepEqual(
		await missingOf({
			[`${COMPONENTS}/Placeholder.tsx`]: "export function Placeholder() { return null; }",
			[file]: PANEL,
		}),
		{ [file]: ["loading", "error", "empty"] },
	);
});

await test("extension components need sibling stories for each state their props carry", async () => {
	const panelFile = `${EXTENSION_COMPONENTS}/Panel.tsx`;
	const storyFile = `${EXTENSION_COMPONENTS}/Panel.stories.tsx`;
	const ready = 'export const Ready = { args: { status: "ready" } };';
	const fixtures = {
		[`${COMPONENTS}/Placeholder.tsx`]: "export function Placeholder() { return null; }",
		"extension/src/lib/status.ts": 'export type Status = "loading" | "error" | "ready";',
		[panelFile]: `
import type { Status } from "~/lib/status";
export function Panel({ status }: { status: Status }) { return null; }
`,
		[storyFile]: ready,
	};
	assert.deepEqual(await missingOf(fixtures), { [panelFile]: ["loading", "error"] });
	assert.deepEqual(
		await missingOf({
			...fixtures,
			[storyFile]: `
${ready}
export const Busy = { args: { status: "loading" } };
export const Failed = { args: { status: "error" } };
`,
		}),
		{},
	);
});

await test("an extension story covers the failure branch with the failed status", async () => {
	const component = `${EXTENSION_COMPONENTS}/Report.tsx`;
	const story = `${EXTENSION_COMPONENTS}/Report.stories.tsx`;
	const fixtures = {
		[`${COMPONENTS}/Placeholder.tsx`]: "export function Placeholder() { return null; }",
		[component]: `
export function Report({ state }: { state: { status: "ready" | "failed" } }) {
	return state.status === "failed" ? <p>We could not load</p> : null;
}
`,
	};
	assert.deepEqual(await missingOf(fixtures), { [component]: ["error"] });
	assert.deepEqual(
		await missingOf({
			...fixtures,
			[story]: 'export const LoadFailed = { args: { state: { status: "failed" } } };',
		}),
		{},
	);
});

await test("a story covers the state its args set, whatever its name", async () => {
	const component = { [`${COMPONENTS}/Panel.tsx`]: PANEL };
	const stories = (body: string) => ({ [`${COMPONENTS}/Panel.stories.tsx`]: body });
	assert.deepEqual(
		await missingOf({
			...component,
			...stories(`
export const WhileThePracticesLoad = { args: { state: { status: "loading" } } };
export const Unavailable = { args: { state: { status: "error", error: new Error("x") } } };
export const NothingYet = { args: { state: { status: "empty" } } };
`),
		}),
		{},
	);
	// A name alone covers nothing: the story must set the state.
	assert.deepEqual(
		await missingOf({
			...component,
			...stories(`
export const Loading = { args: { state: { status: "ready" } } };
export const LoadFailed = {};
export const Empty = { args: { state: { status: "empty" } } };
`),
		}),
		{ [`${COMPONENTS}/Panel.tsx`]: ["loading", "error"] },
	);
});

await test("a story's spreads, module constants and rendered props count", async () => {
	const missing = await missingOf({
		[`${COMPONENTS}/Panel.tsx`]: PANEL,
		[`${COMPONENTS}/Panel.stories.tsx`]: `
const LOADING_ARGS = { state: { status: "loading" } };
const Failed = { args: { state: { status: "error" } } };
export const Busy = { args: LOADING_ARGS };
export const FailedDark = { ...Failed, globals: { theme: "dark" } };
export const Empty = { render: () => <Panel state={{ status: "empty" }} /> };
`,
	});
	assert.deepEqual(missing, {});
});

await test("a child part's state, a control and a play function cover nothing", async () => {
	const missing = await missingOf({
		[`${COMPONENTS}/Drawer.tsx`]:
			"export function Drawer({ loading, isError }: { loading: boolean; isError: boolean }) { return null; }",
		[`${COMPONENTS}/Drawer.stories.tsx`]: `
const meta = {
	args: { loading: false, groups: { status: "loading" }, members: { isError: true } },
	argTypes: { isError: { control: "boolean" }, loading: { control: "boolean" } },
};
export default meta;
export const Default = {
	render: () => <Drawer loading={false}><Child loading isError /></Drawer>,
	play: async ({ canvas }) => { await canvas.findByText("Loading"); return { isError: true }; },
};
`,
	});
	assert.deepEqual(missing, { [`${COMPONENTS}/Drawer.tsx`]: ["loading", "error"] });
});

await test("a state that the props exclude or do not extract needs no story", async () => {
	const missing = await missingOf({
		[`${COMPONENTS}/Region.tsx`]: `
import type { PanelState } from "@/lib/panel-state";
export type RegionState = Exclude<PanelState, { status: "error" | "empty" }>;
export function Region({ state }: { state: RegionState }) { return null; }
`,
		[`${COMPONENTS}/Region.stories.tsx`]:
			'export const Pending = { args: { state: { status: "loading" } } };',
		[`${COMPONENTS}/Picked.tsx`]: `
import type { PanelState } from "@/lib/panel-state";
export function Picked({ state }: { state: Extract<PanelState, { status: "error" | "ready" }> }) { return null; }
`,
		[`${COMPONENTS}/Picked.stories.tsx`]:
			'export const Refused = { args: { state: { status: "error" } } };',
	});
	assert.deepEqual(missing, {});
});

await test("a component with no loading, error or empty signal is not a data region", async () => {
	const missing = await missingOf({
		// A submit, a refresh and the old flag name do not count as an initial load.
		[`${COMPONENTS}/Form.tsx`]:
			"export function Form(props: { pending: boolean; busy?: boolean; isLoading?: boolean }) { return null; }",
		// A nested domain object does not add a signal; neither does a lowercase helper.
		[`${COMPONENTS}/Card.tsx`]: `
interface Row { error: string; status: "error" }
export function Card({ row }: { row: Row }) { return null; }
export function helper({ loading }: { loading: boolean }) { return null; }
`,
		// A domain row passed as a type argument is not props.
		[`${COMPONENTS}/List.tsx`]: `
interface Row { error: string }
type ListProps<T> = { rows: readonly T[] };
export function List({ rows }: ListProps<Row>) { return null; }
`,
		// A vendored primitive is not ours to cover.
		[`${COMPONENTS}/ui/Spinner.tsx`]:
			"export function Spinner({ loading }: { loading: boolean }) { return null; }",
	});
	assert.deepEqual(missing, {});
});

await test("props named loading and error each need their own story", async () => {
	const missing = await missingOf({
		[`${COMPONENTS}/Table.tsx`]:
			"export const Table = ({ loading, error }: { loading?: boolean; error?: unknown }) => null;",
		[`${COMPONENTS}/Table.stories.tsx`]: `
const meta = { args: { loading: false, error: undefined } };
export default meta;
export const Busy = { render: () => <Table loading /> };
export const Settled = { args: { error: null } };
`,
	});
	// `false`, `null` and `undefined` set no state.
	assert.deepEqual(missing, { [`${COMPONENTS}/Table.tsx`]: ["error"] });
});

await test("a prop that ends in Error is an error state, and a story that sets it covers it", async () => {
	const dialog = {
		[`${COMPONENTS}/AmountDialog.tsx`]: `
export interface AmountDialogProps { pending: boolean; serverError?: string | null; }
export function AmountDialog(props: AmountDialogProps) { return null; }
`,
	};
	assert.deepEqual(await missingOf(dialog), { [`${COMPONENTS}/AmountDialog.tsx`]: ["error"] });
	assert.deepEqual(
		await missingOf({
			...dialog,
			[`${COMPONENTS}/AmountDialog.stories.tsx`]:
				'export const ServerRejection = { args: { serverError: "Too large." } };',
		}),
		{},
	);
});

await test("CSF 4 stories cover the states their factories set", async () => {
	assert.deepEqual(
		await missingOf({
			[`${COMPONENTS}/Panel.tsx`]: PANEL,
			[`${COMPONENTS}/Panel.stories.tsx`]: `
const meta = preview.meta({ component: Panel, args: { state: { status: "empty" } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
const Failed = meta.story({ args: { state: { status: "error", error: new Error("x") } } });
export const FailedAgain = Failed.extend({ parameters: { layout: "centered" } });
export const Ready = meta.story();
`,
		}),
		{},
	);
});

await test("a CSF 4 story file without a state still misses it", async () => {
	assert.deepEqual(
		await missingOf({
			[`${COMPONENTS}/Panel.tsx`]: PANEL,
			[`${COMPONENTS}/Panel.stories.tsx`]: `
const meta = preview.meta({ component: Panel, args: { state: { status: "ready" } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
`,
		}),
		{ [`${COMPONENTS}/Panel.tsx`]: ["error", "empty"] },
	);
});

const AUDIT_PANEL = {
	[`${COMPONENTS}/AuditPanel.tsx`]:
		"export function AuditPanel({ loading }: { loading: boolean }) { return null; }",
};
const auditStories = (body: string) => ({ [`${COMPONENTS}/AuditPanel.stories.tsx`]: body });

/** A meta that defaults to loading, an optional story that inherits it, and one that overrides it. */
const inheritedLoading = (inheriting: string) =>
	auditStories(`
const meta = preview.meta({ component: AuditPanel, args: { loading: true } });
${inheriting}
export const Ready = meta.story({ args: { loading: false } });
`);

await test("a meta default covers a state only through a story that lets it stand", async () => {
	// Storybook resolves each story's args as the meta's, then the story's own by top-level key.
	assert.deepEqual(
		await missingOf({
			...AUDIT_PANEL,
			...inheritedLoading("export const Loading = meta.story();"),
		}),
		{},
	);
	assert.deepEqual(await missingOf({ ...AUDIT_PANEL, ...inheritedLoading("") }), {
		[`${COMPONENTS}/AuditPanel.tsx`]: ["loading"],
	});
});

await test("a CSF 3 story that overrides the meta default does not cover it", async () => {
	assert.deepEqual(
		await missingOf({
			...AUDIT_PANEL,
			...auditStories(`
const meta = { component: AuditPanel, args: { loading: true } };
export default meta;
export const Ready = { args: { loading: false } };
`),
		}),
		{ [`${COMPONENTS}/AuditPanel.tsx`]: ["loading"] },
	);
});

await test("a later spread, key or extend replaces a prop the way Storybook merges args", async () => {
	assert.deepEqual(
		await missingOf({
			...AUDIT_PANEL,
			...auditStories(`
const LOADING_ARGS = { loading: true };
const meta = preview.meta({ component: AuditPanel });
const Loading = meta.story({ args: LOADING_ARGS });
export const Ready = Loading.extend({ args: { loading: false } });
export const Settled = meta.story({ args: { ...LOADING_ARGS, loading: false } });
export const Copied = meta.story({ args: { ...Loading.input.args, loading: false } });
`),
		}),
		{ [`${COMPONENTS}/AuditPanel.tsx`]: ["loading"] },
	);
});

await test("a story's state member replaces the meta's whole state", async () => {
	assert.deepEqual(
		await missingOf({
			[`${COMPONENTS}/Panel.tsx`]: PANEL,
			[`${COMPONENTS}/Panel.stories.tsx`]: `
const meta = preview.meta({
	component: Panel,
	args: { state: { status: "error", error: new Error("x") } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({ args: { state: { status: "empty" } } });
`,
		}),
		{ [`${COMPONENTS}/Panel.tsx`]: ["error"] },
	);
});

await test("a story without its own render renders through the meta's", async () => {
	assert.deepEqual(
		await missingOf({
			[`${COMPONENTS}/Panel.tsx`]: PANEL,
			[`${COMPONENTS}/Panel.stories.tsx`]: `
const meta = { render: () => <Panel state={{ status: "loading" }} /> };
export default meta;
export const Busy = {};
export const Failed = { args: { state: { status: "error" } }, render: () => <Panel state={{ status: "error" }} /> };
export const Empty = { args: { state: { status: "empty" } }, render: () => <Panel state={{ status: "empty" }} /> };
`,
		}),
		{},
	);
});
