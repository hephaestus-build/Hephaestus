import { useState } from "react";
import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Jump, useJourney, type Visit } from "./journey";

const sources = [
	{
		provider: "GitHub",
		host: "github.com",
		icon: GitHubIcon,
		root: "Atlas",
		kind: "Organization",
		group: "Platform",
		child: "Team",
		role: "Member",
		scope: "Workspace roster and repositories",
	},
	{
		provider: "GitLab",
		host: "git.example",
		icon: GitLabIcon,
		root: "Studio",
		kind: "Group",
		group: "Mobile",
		child: "Subgroup",
		role: "Developer",
		scope: "Projects only · No workspace access",
	},
] as const;

export function People({
	visit,
	excluded,
	setExcluded,
}: {
	visit: Visit;
	excluded: boolean;
	setExcluded: (value: boolean) => void;
}) {
	const { backLink, admin, go, workspace } = useJourney();
	const { page, selection } = visit;
	const [preview, setPreview] = useState(false);
	if (workspace !== "Atlas") {
		return (
			<PageLayout width="focused">
				<PageHeader title="People" description={workspace} back={backLink} />
				<Section title="Directory">
					<p>Ana Reed · Member</p>
				</Section>
			</PageLayout>
		);
	}
	const manage = admin ? (
		<Button variant="outline" onClick={() => go("Manage access")}>
			Manage access
		</Button>
	) : undefined;
	const access = (
		<DescriptionList>
			<DescriptionListRow label="Workspace access">
				GitHub · Atlas organization roster
			</DescriptionListRow>
			<DescriptionListRow label="Role">
				Admin · Assigned by an Atlas owner. Sync keeps this role while Sam is a member.
			</DescriptionListRow>
			<DescriptionListRow label="GitLab">
				Project membership grants no access to Atlas.
			</DescriptionListRow>
		</DescriptionList>
	);
	const work = (
		<DescriptionList>
			<DescriptionListRow label="GitHub · API">
				atlas/imports{excluded ? " · atlas/demo excluded at API" : ", atlas/demo"}
			</DescriptionListRow>
			<DescriptionListRow label="GitLab · API">studio/mobile, atlas/demo</DescriptionListRow>
		</DescriptionList>
	);
	if (page === "Manage access") {
		return (
			<PageLayout width="reading">
				<PageHeader title="Manage access" back={backLink} />
				<Section title="Sam Vale">{access}</Section>
				<Section title="Jo Finch">Contributor through GitLab Mobile · No Atlas access</Section>
			</PageLayout>
		);
	}
	if (page === "Sam Vale") {
		return (
			<PageLayout width="focused">
				<PageHeader
					title="Sam Vale"
					back={backLink}
					description="Two verified accounts · Synced at 08:45 UTC"
					actions={manage}
				/>
				<Section title="Where does Sam belong?">
					<DescriptionList>
						{sources.map((source) => (
							<DescriptionListRow key={source.provider} label={source.host} icon={<source.icon />}>
								<Jump to={source.provider}>
									{source.root} → {source.group} → API
								</Jump>
								<p>
									{source.role} ·{" "}
									{source.provider === "GitHub"
										? "Direct team membership"
										: "Inherited from Mobile"}
								</p>
							</DescriptionListRow>
						))}
					</DescriptionList>
				</Section>
				<Section title="What access does Sam have?">{access}</Section>
				<Section title="Which work appears?">
					{work}
					<Jump to="Filtered work">View Sam’s work</Jump>
				</Section>
			</PageLayout>
		);
	}
	const source = sources.find((row) => row.provider === page);
	if (source) {
		return (
			<PageLayout width="reading">
				<PageHeader
					title={`${source.provider} · API`}
					back={backLink}
					description={`${source.host} → ${source.root} → ${source.group} → API`}
				/>
				<Section title={source.scope}>
					<p>Membership comes from {source.provider}. Change it there.</p>
					<p>
						{page === "GitHub"
							? "Repositories · atlas/imports, atlas/demo"
							: "Projects · studio/mobile, atlas/demo"}
					</p>
					<p>Provider reviews · No label filter</p>
					{page === "GitHub" && (
						<>
							<p>
								{excluded
									? "atlas/demo is excluded at API."
									: "Both repositories appear in this team’s work."}
							</p>
							{admin && (
								<div>
									{preview ? (
										<div className="space-y-3">
											<p>
												Excluding atlas/demo removes it from API and Platform activity, workspace
												conversations and checkouts. The GitLab project stays visible.
											</p>
											<div className="flex gap-2">
												<Button
													onClick={() => {
														setExcluded(true);
														setPreview(false);
													}}
												>
													Exclude repository
												</Button>
												<Button variant="outline" onClick={() => setPreview(false)}>
													Cancel
												</Button>
											</div>
										</div>
									) : (
										<Button
											variant="outline"
											onClick={() => {
												if (excluded) {
													setExcluded(false);
												} else {
													setPreview(true);
												}
											}}
										>
											{excluded ? "Restore atlas/demo" : "Exclude atlas/demo"}
										</Button>
									)}
								</div>
							)}
						</>
					)}
					<Jump to="Filtered work" selection={source.provider}>
						Open filtered work
					</Jump>
				</Section>
			</PageLayout>
		);
	}
	if (page === "Filtered work") {
		return (
			<PageLayout width="reading">
				<PageHeader title="Work" back={backLink} description={selection ?? "Sam Vale · Atlas"} />
				{selection !== "GitLab" && (
					<Section title="GitHub · Platform → API">
						<p>atlas/imports · PR 44 · Limit retries</p>
						{!excluded && <p>atlas/demo · Issue 12 · Update samples</p>}
					</Section>
				)}
				{selection !== "GitHub" && (
					<Section title="GitLab · Mobile → API">
						<p>studio/mobile · Merge request !8 · Allow offline edits</p>
						<p>atlas/demo · Issue 3 · Restore draft</p>
					</Section>
				)}
			</PageLayout>
		);
	}
	return (
		<PageLayout width="focused">
			<PageHeader
				title="People"
				description="Atlas · Synced at 08:45 UTC"
				back={backLink}
				actions={manage}
			/>
			<Section title="Directory">
				<div className="flex flex-wrap items-center justify-between gap-2 border-b pb-3 text-sm">
					<PeopleLink
						subject={{ kind: "person", name: "Sam Vale" }}
						render={
							<a
								href="#sam"
								onClick={(event) => {
									event.preventDefault();
									go("Sam Vale");
								}}
							/>
						}
					/>
					<span>GitHub and GitLab · API</span>
				</div>
				<div className="flex flex-wrap justify-between gap-2 text-sm">
					<span>Jo Finch</span>
					<span>GitLab · Mobile · Contributor</span>
				</div>
			</Section>
			<Section title="Sources">
				<div className="grid gap-6 md:grid-cols-2">
					{sources.map((row) => (
						<div key={row.host} className="space-y-3 text-sm">
							<h3 className="flex items-center gap-2 font-semibold">
								<row.icon aria-hidden className="size-5" />
								{row.provider} · {row.host}
							</h3>
							<p className="text-muted-foreground">{row.scope}</p>
							<p>
								{row.kind} · {row.root}
							</p>
							<div className="ms-2 space-y-3 border-s ps-5">
								<p>
									{row.child} · {row.group}
								</p>
								<div className="ms-2 border-s ps-5">
									<Jump to={row.provider}>{row.child} · API</Jump>
								</div>
							</div>
						</div>
					))}
				</div>
			</Section>
		</PageLayout>
	);
}
