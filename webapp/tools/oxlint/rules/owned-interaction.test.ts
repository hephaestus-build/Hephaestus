import { existsSync, readFileSync } from "node:fs";
import path from "node:path";

import { describe, expect, it } from "vitest";

import { ruleTester } from "../rule-tester.ts";
import {
	BASELINE_FILE,
	type Baseline,
	ownedInteraction,
	toBaseline,
	WEBAPP_ROOT,
} from "./owned-interaction.ts";

const filename = path.join(WEBAPP_ROOT, "src/components/example/Example.tsx");

/** A case for `Example.tsx` with the baseline it is judged against. */
function at(code: string, baseline: Baseline = {}) {
	return { code, filename, options: [{ baseline }] };
}

/** A primitive with one slot, whose options and other members each case writes. */
function primitive(slot: string, members = "", head = CORE_IMPORT, callee = "definePrimitive") {
	return at(
		`${head}\nconst p = ${callee}({ name: "example", ${members} slots: (slot) => ({ item: slot({ ${slot} }) }) });`,
	);
}
const CORE_IMPORT = 'import { definePrimitive } from "@ui-sdk/core";';
const PRESSED = 'attrs: (state) => ({ type: "button", "aria-pressed": String(state.on) })';
const ROVING = "press: ({ api }) => api.roving.focus(key)";

ruleTester.run("owned-interaction", ownedInteraction, {
	valid: [
		// The two forms that UI SDK documents for a primitive, from any function shape.
		primitive(PRESSED),
		primitive('attrs: (state) => { return { "aria-expanded": String(state.open) }; }'),
		primitive('attrs(state) { return { "aria-checked": String(state.on) }; }'),
		primitive(ROVING),
		primitive(PRESSED, "api: (context) => ({ first: () => roving.focus(key) }),"),
		// The import decides, not the local name.
		primitive(
			`${PRESSED}, ${ROVING}`,
			"",
			'import { definePrimitive as primitive } from "@ui-sdk/core";',
			"primitive",
		),
		// Names and descriptions are not state.
		at(
			'const a = <div aria-label="Filters" aria-labelledby={id} aria-describedby={hint} aria-hidden aria-live="polite" aria-invalid={bad} aria-disabled aria-busy aria-required />;',
		),
		// Landmarks, structure and live regions are not widgets.
		...["region", "status", "group", "list", "listitem", "img", "presentation", "none"].map(
			(role) => at(`const b = <div role="${role}" />;`),
		),
		at('const c = <div role={named ? "region" : undefined} />;'),
		// A role decided at runtime is not one the rule can read.
		at("const d = <div role={role} />;"),
		at('const e = { role: "region", "aria-label": "Filters" };'),
		// Other events, and reading or removing an attribute.
		at('window.addEventListener("resize", onResize);'),
		at('window.removeEventListener("keydown", onKeyDown);'),
		at('el.removeAttribute("aria-expanded"); el.getAttribute("aria-selected");'),
		at('el.setAttribute("aria-label", "Close");'),
		// A call named `focus` that is not a method of an element.
		at("focus();"),
		// Forwarding a caller's handler and destructuring props own nothing.
		at("const { onKeyDown, ...rest } = props; props.onKeyDown?.(event);"),
		// The baseline allows exactly what the file has.
		at("const e = <div onKeyDown={handle} />;", {
			"src/components/example/Example.tsx": { keydown: 1 },
		}),
		at('ref.current?.focus(); const f = <button aria-expanded={open} role="tab" />;', {
			"src/components/example/Example.tsx": { focus: 1, aria: 1, role: 1 },
		}),
		// Another file's entry does not apply here.
		at("const g = 1;", { "src/components/other/Other.tsx": { focus: 1 } }),
		// A name passed to a UI SDK part replaces its own (`@ui-sdk/react` docs, parts-and-composition.md).
		at(
			'import { Tabs } from "@ui-sdk/react/tabs";\nconst h = <Tabs.List aria-label="Sections" aria-labelledby={id} aria-description="Practice areas" className="flex" />;',
		),
		// Our own elements and components keep their `data-slot`, roles and ARIA names.
		at(
			'import { Button } from "@/components/ui/button";\nconst i = <><div data-slot="card" role="region" aria-hidden /><Button data-slot="action" aria-describedby={hint} /></>;',
		),
		// Another UI SDK package is not a part.
		at(
			'import { shortcut } from "@ui-sdk/core/shortcuts";\nconst j = <shortcut.Hint aria-hidden />;',
		),
		// Usage that a UI SDK docs page writes itself (scroll-area.md), also under another local name.
		at(
			'import { ScrollAreaViewport as Viewport } from "@ui-sdk/react/scroll-area";\nconst m = <Viewport role="region" aria-label="Messages" />;',
		),
		// The app controls pending while a request runs, independently of the SDK's activation.
		{
			...at(
				'import { Switch as Base } from "@ui-sdk/react/switch"; const a = <Base aria-busy={pending} />;',
			),
			filename: path.join(WEBAPP_ROOT, "src/components/ui/switch.tsx"),
		},
		{
			...at(
				'import { Button } from "@ui-sdk/react/button"; const a = <Button aria-busy={pending} />;',
			),
			filename: path.join(WEBAPP_ROOT, "src/components/ui/button.tsx"),
		},
		{
			...at(
				'import { SelectTrigger } from "@ui-sdk/react/select"; const a = <SelectTrigger aria-busy={pending} />;',
			),
			filename: path.join(WEBAPP_ROOT, "src/components/ui/select.tsx"),
		},
		// State through the part's props, not its attributes.
		at('import { Toggle } from "@ui-sdk/react/toggle";\nconst k = <Toggle pressed={on} />;'),
		// The baseline allows the part attributes the file has.
		at(
			'import { Tree } from "@ui-sdk/react/tree";\nconst l = <Tree.Item aria-describedby={id} />;',
			{
				"src/components/example/Example.tsx": { part: 1 },
			},
		),
	],
	invalid: [
		{
			...at(
				'import { Switch } from "@ui-sdk/react/switch"; const a = <Switch aria-busy={pending} />;',
			),
			errors: [{ messageId: "part" }],
		},
		{
			...at(
				'import { Switch, SwitchThumb } from "@ui-sdk/react/switch"; const a = <Switch aria-checked={pending}><SwitchThumb aria-busy={pending} /></Switch>;',
			),
			errors: [{ messageId: "part" }, { messageId: "part" }],
		},
		// Outside a primitive, both forms count.
		{ ...at("api.roving.focus(key);"), errors: [{ messageId: "focus" }] },
		{
			...at('const item = slot({ attrs: () => ({ "aria-pressed": "true" }) });'),
			errors: [{ messageId: "aria" }],
		},
		{
			// A file that defines a primitive gets no exception for the rest of its code.
			...at(
				`${CORE_IMPORT}\nconst p = definePrimitive({}); roving.focus(key); const a = { "aria-pressed": on };`,
			),
			errors: [{ messageId: "focus" }, { messageId: "aria" }],
		},
		// A `definePrimitive` that is not the UI SDK's: local, shadowed, or from another module.
		{
			...primitive(`${PRESSED}, ${ROVING}`, "", "function definePrimitive(options) {}"),
			errors: [{ messageId: "aria" }, { messageId: "focus" }],
		},
		{
			...at(
				`${CORE_IMPORT}\nfunction make(definePrimitive) { return definePrimitive({ slots: (slot) => ({ item: slot({ ${PRESSED}, ${ROVING} }) }) }); }`,
			),
			errors: [{ messageId: "aria" }, { messageId: "focus" }],
		},
		{
			...primitive(`${PRESSED}, ${ROVING}`, "", 'import { definePrimitive } from "./primitive";'),
			errors: [{ messageId: "aria" }, { messageId: "focus" }],
		},
		{
			// Another export under the same local name.
			...primitive(
				`${PRESSED}, ${ROVING}`,
				"",
				'import { createStore as definePrimitive } from "@ui-sdk/core";',
			),
			errors: [{ messageId: "aria" }, { messageId: "focus" }],
		},
		// Inside a primitive, the rest still counts: a focus move on anything but `roving`,
		{ ...primitive("bind: (el) => el.focus()"), errors: [{ messageId: "focus" }] },
		{ ...primitive("bind: () => roving.current.focus()"), errors: [{ messageId: "focus" }] },
		// an attribute or a key handler set by hand, an interactive role in `attrs`,
		{
			...primitive('bind: (el) => el.setAttribute("aria-pressed", "true")'),
			errors: [{ messageId: "aria" }],
		},
		// also on an object named `roving`, whose `focus` alone is documented,
		{
			...primitive('bind: () => roving.setAttribute("aria-pressed", "true")'),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive('bind: () => roving.addEventListener("keydown", handle)'),
			errors: [{ messageId: "keydown" }],
		},
		{
			...primitive("on: { focus: () => render(<div onKeyDown={handle} />) }"),
			errors: [{ messageId: "keydown" }],
		},
		{ ...primitive("attrs: () => ({ onKeyDown: handle })"), errors: [{ messageId: "keydown" }] },
		{ ...primitive('attrs: () => ({ role: "button" })'), errors: [{ messageId: "role" }] },
		// and ARIA state anywhere but in the object that a slot's `attrs` returns.
		{
			...primitive('state: () => ({ "aria-pressed": "true" })'),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive('[attrs]: () => ({ "aria-pressed": "true" })'),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive('attrs: () => ({ nested: { "aria-pressed": "true" } })'),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive(
				'attrs: () => { function other() { return { "aria-pressed": "true" }; } return other(); }',
			),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive("type: 1", 'api: () => ({ attrs: () => ({ "aria-pressed": "true" }) }),'),
			errors: [{ messageId: "aria" }],
		},
		{
			...primitive(
				"type: 1",
				'api: (slot) => slot({ attrs: () => ({ "aria-pressed": "true" }) }),',
			),
			errors: [{ messageId: "aria" }],
		},
		{
			// The allowlist names one part and one value: another value, another part or a runtime role still counts.
			...at(
				'import { ScrollArea, ScrollAreaViewport } from "@ui-sdk/react/scroll-area";\nconst a = <><ScrollAreaViewport role="list" /><ScrollArea role="region" /><ScrollAreaViewport role={role} /></>;',
			),
			errors: [
				{ messageId: "part", line: 2, column: 33 },
				{ messageId: "part", line: 2, column: 59 },
				{ messageId: "part", line: 2, column: 95 },
			],
		},
		{
			...at("const a = <div onKeyDown={handle} onKeyUpCapture={handle} />;"),
			errors: [
				{ messageId: "keydown", line: 1, column: 16 },
				{ messageId: "keydown", line: 1, column: 35 },
			],
		},
		{
			...at('window.addEventListener("keydown", onKeyDown);'),
			errors: [{ messageId: "keydown", line: 1, column: 1 }],
		},
		{
			...at("document.addEventListener(`keyup`, onKeyUp);"),
			errors: [{ messageId: "keydown" }],
		},
		{
			...at("const props = { onKeyDown(event) { mark(event); } };"),
			errors: [{ messageId: "keydown", line: 1, column: 17 }],
		},
		{
			...at('const props = { "aria-expanded": open, role: active ? "tab" : "presentation" };'),
			errors: [
				{ messageId: "aria", line: 1, column: 17 },
				{ messageId: "role", line: 1, column: 40 },
			],
		},
		{
			...at("el.focus();\nref.current?.focus({ preventScroll: true });"),
			errors: [
				{ messageId: "focus", line: 1, column: 1 },
				{ messageId: "focus", line: 2, column: 1 },
			],
		},
		{
			...at(
				'const a = <button aria-expanded={open} aria-controls={id} aria-pressed aria-current="page" />;',
			),
			errors: [
				{ messageId: "aria", column: 19 },
				{ messageId: "aria", column: 40 },
				{ messageId: "aria", column: 59 },
				{ messageId: "aria", column: 72 },
			],
		},
		{
			...at('el.setAttribute("aria-selected", "true"); el.toggleAttribute("aria-checked");'),
			errors: [{ messageId: "aria" }, { messageId: "aria" }],
		},
		{
			...at(
				'const a = <div role="button" />;\nconst b = <li role={active ? "option" : "listitem"} />;',
			),
			errors: [
				{ messageId: "role", line: 1, column: 16 },
				{ messageId: "role", line: 2, column: 15 },
			],
		},
		{
			...at(
				'import { PaginationList as List } from "@ui-sdk/react/pagination";\nconst a = <List data-slot="pagination-list" role="list" aria-hidden="true" aria-describedby={id} />;',
			),
			errors: [
				{ messageId: "part", line: 2, column: 17 },
				{ messageId: "part", line: 2, column: 45 },
				{ messageId: "part", line: 2, column: 57 },
				{ messageId: "part", line: 2, column: 76 },
			],
		},
		{
			// A namespace import and a member element: `Tabs.Tab` is a part of `@ui-sdk/react/tabs`.
			...at(
				'import * as Tabs from "@ui-sdk/react/tabs";\nconst a = <Tabs.Tab aria-selected={on} role="tab" />;',
			),
			errors: [
				{ messageId: "part", line: 2, column: 21 },
				{ messageId: "part", line: 2, column: 40 },
			],
		},
		{
			// The package root counts too, and an import after its use still marks the part.
			...at(
				'const a = <ScrollArea role="region" aria-label="Messages" />;\nimport { ScrollArea } from "@ui-sdk/react";',
			),
			errors: [{ messageId: "part", line: 1, column: 23 }],
		},
		{
			// State ARIA on a part counts once, as `part`, and not again as `aria`.
			...at(
				'import { Button } from "@ui-sdk/react/button";\nconst a = <Button aria-pressed={on} />;',
				{ "src/components/example/Example.tsx": { aria: 1 } },
			),
			errors: [
				{
					messageId: "stale",
					data: { allowed: "1", kind: "aria", found: "0" },
					line: 1,
					column: 1,
				},
				{ messageId: "part", line: 2, column: 19 },
			],
		},
		{
			// Over the allowance: the occurrences past it, in source order, are reported.
			...at("first.focus();\nsecond.focus();\nthird.focus();", {
				"src/components/example/Example.tsx": { focus: 2 },
			}),
			errors: [{ messageId: "focus", line: 3, column: 1 }],
		},
		{
			// Under the allowance: the entry is lowered, so the baseline equals the code.
			...at("only.focus();", {
				"src/components/example/Example.tsx": { focus: 3, aria: 1 },
			}),
			errors: [
				{
					messageId: "stale",
					data: { allowed: "3", kind: "focus", found: "1" },
					line: 1,
					column: 1,
				},
				{
					messageId: "stale",
					data: { allowed: "1", kind: "aria", found: "0" },
					line: 1,
					column: 1,
				},
			],
		},
	],
});

describe("owned-interaction baseline", () => {
	const baseline = toBaseline(JSON.parse(readFileSync(BASELINE_FILE, "utf8")));

	// A deleted or renamed file leaves an entry the rule never visits.
	it("names only files that exist", () => {
		const missing = Object.keys(baseline).filter(
			(file) => !existsSync(path.join(WEBAPP_ROOT, file)),
		);
		expect(missing).toStrictEqual([]);
	});

	// `toBaseline` refuses a zero count, so an entry with no kind is the one empty shape left.
	it("gives every entry a count", () => {
		const empty = Object.entries(baseline)
			.filter(([, counts]) => Object.keys(counts).length === 0)
			.map(([file]) => file);
		expect(empty).toStrictEqual([]);
	});

	it("keeps its keys sorted, so parallel shrinks rarely conflict", () => {
		const keys = Object.keys(baseline);
		expect(keys).toStrictEqual(keys.toSorted());
	});
});
