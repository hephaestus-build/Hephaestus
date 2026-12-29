import { useState } from "react";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { administration, members, Jump, useJourney, type Page, type Visit } from "./journey";
import { examples } from "./review-examples";

export function Destinations({ visit, first }: { visit: Visit; first: boolean }) {
	const { page, selection, records } = visit;
	const { backLink, admin, workspace, workflowName, go, back } = useJourney();
	const [query, setQuery] = useState("");
	const [sent, setSent] = useState(false);
	if (page === "No workspace") {
		return (
			<EmptyState
				headingLevel={1}
				variant="plain"
				title="No workspace"
				description="Ask a workspace owner to invite you, or create a workspace."
				action={<Button onClick={() => go("Create workspace")}>Create workspace</Button>}
			/>
		);
	}
	const search: Page[] = workspace
		? [
				...[...members, ...(admin ? administration : [])].map(([key]) => key),
				"Profile",
				"Account settings",
				...(admin ? ["Practice setup" as const, "Saved cases" as const] : []),
			]
		: ["Profile", "Account settings", "Create workspace"];
	return (
		<PageLayout width="reading">
			<PageHeader
				title={page === "Records" ? `${selection ?? "Records"} · ${records?.length ?? 0}` : page}
				back={backLink}
			/>
			{page === "Search" && (
				<>
					<Input
						aria-label="Search pages"
						placeholder="Search pages"
						value={query}
						onChange={(event) => setQuery(event.currentTarget.value)}
					/>
					<ul className="divide-y">
						{search
							.map((name) => ({ name, label: name === "Workflows" ? workflowName : name }))
							.filter(({ label }) => label.toLowerCase().includes(query.toLowerCase()))
							.map(({ name, label }) => (
								<li className="py-2" key={name}>
									<Jump to={name}>{label}</Jump>
								</li>
							))}
					</ul>
				</>
			)}
			{page === "Records" && records?.length === 0 && <p>No records match these filters.</p>}
			{page === "Records" && (
				<ol className="list-inside list-decimal divide-y text-sm">
					{records?.map((row, index) => (
						<li className="py-2" key={index}>
							{row}
						</li>
					))}
				</ol>
			)}
			{(page === "Work" || page === "Reviews") && (
				<Section
					title={page === "Work" ? "Yours" : "Recent reviews"}
					actions={
						page === "Work" ? (
							<Button variant="outline" onClick={() => go("Reviews")}>
								Reviews
							</Button>
						) : undefined
					}
				>
					{first ? (
						<p>No work yet. Your contributions will appear here.</p>
					) : (
						<div className="flex flex-col items-start gap-3">
							<Jump to="Review result">PR 38 · Document the release decision</Jump>
							{admin && <Jump to="Review run">PR 42 · Retry failed imports</Jump>}
							{examples.map(({ item }) => {
								const Icon = reviewedWorkIcon(item.kind, item.provider);
								return (
									<div key={item.id} className="flex items-center gap-2">
										<Icon aria-hidden className="size-4 shrink-0" />
										<Jump to="Review result" selection={item.id}>
											{item.label} · {item.title}
										</Jump>
									</div>
								);
							})}
						</div>
					)}
				</Section>
			)}
			{page === "Integrations" && (
				<Section title="Connected sources">
					<p>GitHub · Atlas · Read access</p>
					<p>GitLab · Studio · Projects only</p>
					<p>Outline · Release documents</p>
					<p>Slack · #launch</p>
					<Jump to="People">View membership sources</Jump>
				</Section>
			)}
			{page === "AI models" && (
				<Section title="Usage and budget">
					<p>Spruce · Reviews with the Atlas provider</p>
					<p>Spruce Mini · Shared models have reached the monthly budget.</p>
					<p>Calls without a price stay out of confirmed costs.</p>
					<Jump to="History">Inspect recent usage</Jump>
				</Section>
			)}
			{page === "Settings" && (
				<Section title="Atlas">
					<p>Workspace settings · Reviews and feedback</p>
					<Jump to="Workspace setup">Open mentoring setup</Jump>
					<Jump to="Practice setup">Practice setup</Jump>
				</Section>
			)}
			{page === "Account settings" && (
				<Section title="Ana Reed">
					<p>ana@example.org · Email notifications on</p>
					<Jump to="Profile">Profile</Jump>
				</Section>
			)}
			{page === "Create workspace" && (
				<Section title="Workspace name">
					<Input
						aria-label="Workspace name"
						value={query}
						onChange={(event) => setQuery(event.currentTarget.value)}
					/>
					<p>This preview doesn’t create workspaces.</p>
					<Button variant="outline" onClick={back}>
						Cancel
					</Button>
				</Section>
			)}
			{page === "Help" && (
				<p>Switch workspaces above the navigation. Open your account menu to find your profile.</p>
			)}
			{page === "Send feedback" && (
				<>
					<Textarea
						aria-label="Feedback"
						value={query}
						onChange={(event) => setQuery(event.currentTarget.value)}
					/>
					<Button disabled={!query.trim()} onClick={() => setSent(true)}>
						Save locally
					</Button>
					{sent && <p>Draft saved in this preview.</p>}
				</>
			)}
			{page === "Sign out" && (
				<>
					<p>This preview leaves your session open.</p>
					<Button onClick={back}>Return to preview</Button>
				</>
			)}
		</PageLayout>
	);
}
