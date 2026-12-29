import { Activity, useLayoutEffect, useRef, useState } from "react";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { focusOnArrival } from "@/lib/focus-on-arrival";
import { Destinations } from "./Destinations";
import { Frame } from "./Frame";
import {
	administration,
	members,
	Destination,
	type Scenario,
	type Visit,
	type Journey,
} from "./journey";
import { Mentoring, useProfile } from "./Mentoring";
import { Overview } from "./Overview";
import { People } from "./People";
import { Results, RunDetail, RunList } from "./Runs";
import { Workflows, useWorkflow } from "./Workflows";

interface Position {
	top: number;
	focus: Element | null;
}
interface Entry extends Visit {
	position?: Position;
	id?: string;
}
export function Navigation(scenario: Scenario) {
	const [workspace, setWorkspace] = useState(scenario.workspaces === "none" ? "" : "Atlas");
	const [workflowName, setName] = useState("Workflows");
	const [finished, setFinished] = useState(
		["History", "Delivery actions"].includes(scenario.start),
	);
	const [testCancelled, setTestCancelled] = useState(false);
	const [excluded, setExcluded] = useState(false);
	const [entries, setEntries] = useState<Entry[]>([{ page: scenario.start }]);
	const [index, setIndex] = useState(0);
	const current = entries[index] ?? entries[0];
	const atlas = useProfile(scenario.firstDay === true);
	const studio = useProfile(true);
	const harbor = useProfile(true);
	const workflow = useWorkflow();
	const first = scenario.firstDay === true || workspace !== "Atlas";
	const profile =
		new Map([
			["Atlas", atlas],
			["Studio", studio],
		]).get(workspace) ?? harbor;
	const panel = useRef<HTMLDivElement>(null);
	const [session, setSession] = useState(() => crypto.randomUUID());
	useLayoutEffect(() => {
		const initial: unknown = window.history.state;
		const restore = window.history.scrollRestoration;
		window.history.scrollRestoration = "manual";
		window.history.replaceState(`${session}0`, "");
		const move = (event: PopStateEvent) => {
			const key: unknown = event.state;
			if (typeof key === "string" && key.startsWith(session)) {
				const next = Number(key.slice(session.length));
				if (Number.isInteger(next) && next >= 0) {
					setIndex(next);
				}
			}
		};
		window.addEventListener("popstate", move);
		return () => {
			window.removeEventListener("popstate", move);
			window.history.scrollRestoration = restore;
			window.history.replaceState(initial, "");
		};
	}, [session]);
	useLayoutEffect(() => {
		const position = current?.position;
		if (position?.focus instanceof HTMLElement) {
			focusOnArrival(position.focus);
		} else if (index > 0) {
			focusOnArrival(panel.current);
		}
		window.scrollTo(0, position?.top ?? 0);
		if (!position && current?.page === "Activity" && current.records?.[0] !== undefined) {
			document.getElementById(current.records[0])?.scrollIntoView({ block: "center" });
		}
	}, [current, index]);
	if (!current) {
		return null;
	}
	const go: Journey["go"] = (page, selection, records) => {
		const position = { top: window.scrollY, focus: document.activeElement };
		setEntries([
			...entries.slice(0, index),
			{ ...current, position },
			{ page, selection, records, id: crypto.randomUUID() },
		]);
		window.history.pushState(session + String(index + 1), "");
		setIndex(index + 1);
	};
	const journey: Journey = {
		go,
		back: () => window.history.back(),
		previous:
			[...members, ...administration].some(([name]) => name === current.page) ||
			[
				"History",
				"Delivery actions",
				"Search",
				"Profile",
				"Account settings",
				"Help",
				"Send feedback",
				"Sign out",
			].includes(current.page)
				? undefined
				: entries[index - 1]?.page,
		admin: scenario.reader !== "member" && workspace === "Atlas" && scenario.native !== true,
		native: scenario.native === true,
		workspace,
		workflowName,
		outcome: scenario.outcome ?? "Sent",
		production: workflow.production,
		finished,
		finish: () => setFinished(true),
		testCancelled,
		cancelTest: () => setTestCancelled(true),
	};
	function screen(visit: Visit) {
		const { page } = visit;

		if (["Overview", "Activity"].includes(page)) {
			return <Overview visit={visit} />;
		}
		if (["Runs", "Waiting", "Running", "History", "Delivery actions"].includes(page)) {
			return <RunList page={page} />;
		}
		if (
			[
				"Private turn",
				"Test run",
				"Active test",
				"Active turn",
				"Review run",
				"Mentor turn",
				"Held",
				"Cancelled",
			].includes(page)
		) {
			return <RunDetail {...visit} />;
		}
		if (["Saved results", "Delivery", "Failure details", "Review result"].includes(page)) {
			return <Results {...visit} />;
		}
		if (
			["People", "Sam Vale", "GitHub", "GitLab", "Manage access", "Filtered work"].includes(page)
		) {
			return <People visit={visit} excluded={excluded} setExcluded={setExcluded} />;
		}
		if (
			[
				"Mentoring",
				"Profile",
				"Ask Hephaestus",
				"Goal",
				"Introduction",
				"Workspace setup",
			].includes(page)
		) {
			return <Mentoring page={page} profile={profile} first={first} />;
		}
		if (
			[
				"Practices",
				"Guide",
				"Practice setup",
				"Workflow version",
				"Workflows",
				"Versions",
				"Used by",
				"Saved cases",
				"Save as test case",
				"Tests",
				"Test plan",
				"Attempt",
				"Comparison",
				"Activate",
				"Production runs",
				"Production review",
				"Source",
			].includes(page)
		) {
			return <Workflows visit={visit} workflow={workflow} first={first} />;
		}
		return <Destinations visit={visit} first={first} />;
	}
	return (
		<Destination value={journey}>
			<Frame
				scenario={scenario}
				page={current.page}
				switchTo={(name) => {
					setWorkspace(name);
					setIndex(0);
					setEntries([{ page: "Mentoring" }]);
					setSession(crypto.randomUUID());
				}}
			>
				{scenario.compareNames === true && (
					<div className="mx-auto mb-5 w-full max-w-4xl max-md:ps-12 max-md:pt-3">
						<SegmentedControl
							aria-label="Sidebar label"
							value={workflowName}
							onValueChange={(name) => {
								if (name !== null) {
									setName(name);
								}
							}}
						>
							{["Workflows", "Automations"].map((label) => (
								<SegmentedControlItem key={label} value={label}>
									{label}
								</SegmentedControlItem>
							))}
						</SegmentedControl>
					</div>
				)}
				<div ref={panel} tabIndex={-1} className="focus-visible:outline-hidden">
					{entries.map((visit, i) => (
						<Activity key={visit.id ?? workspace} mode={i === index ? "visible" : "hidden"}>
							{screen(visit)}
						</Activity>
					))}
				</div>
			</Frame>
		</Destination>
	);
}
