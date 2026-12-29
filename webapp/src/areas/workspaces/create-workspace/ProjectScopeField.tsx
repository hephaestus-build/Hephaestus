import { TriangleAlertIcon } from "lucide-react";
import { useId } from "react";

import type { GitLabProject } from "@/api/types.gen";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";

import { PagedChoiceList, type PagedChoices } from "./PagedChoiceList";
import type { ProjectScope } from "./wizard-context";

export interface ProjectScopeFieldProps {
	scope: ProjectScope;
	onScopeChange: (scope: ProjectScope) => void;
	/** The chosen project IDs, on this page or another. */
	selectedIds: readonly number[];
	/** How many projects chosen before a new sign-in the list has not shown yet. They are not selected. */
	unlistedCount?: number;
	onSelectedChange: (projectId: number, selected: boolean) => void;
	/** The projects to choose from. Shown only while the scope is selected projects. */
	choices: PagedChoices<GitLabProject>;
	onSearch: (search: string) => void;
	onPreviousPage: () => void;
	onNextPage: () => void;
}

/**
 * Which of the group's projects the workspace monitors. All projects is the default and needs no
 * list; choosing selected projects lists the group's projects a page at a time, and a choice stays
 * when the page or the search changes.
 */
export function ProjectScopeField({
	scope,
	onScopeChange,
	selectedIds,
	unlistedCount = 0,
	onSelectedChange,
	choices,
	onSearch,
	onPreviousPage,
	onNextPage,
}: ProjectScopeFieldProps) {
	const id = useId();
	return (
		<FieldSet>
			<FieldLegend variant="label">Projects to monitor</FieldLegend>
			<FieldDescription>
				Your selection determines which projects supply merge requests and issues. With all
				projects, members come from the whole group. With selected projects, members need access
				granted by a selected project or an intervening subgroup. Teams still sync from the whole
				group.
			</FieldDescription>
			<RadioGroup
				value={scope}
				onValueChange={(value) => onScopeChange(value)}
				aria-label="Projects to monitor"
			>
				<Field orientation="horizontal">
					<RadioGroupItem id={`${id}-all`} value="ALL" />
					<FieldContent>
						<FieldLabel htmlFor={`${id}-all`}>All projects</FieldLabel>
						<FieldDescription>
							Every project in the group and its subgroups, including projects added later.
						</FieldDescription>
					</FieldContent>
				</Field>
				<Field orientation="horizontal">
					<RadioGroupItem id={`${id}-selected`} value="SELECTED" />
					<FieldContent>
						<FieldLabel htmlFor={`${id}-selected`}>Selected projects</FieldLabel>
						<FieldDescription>
							Only the projects you choose. Projects added to the group later aren’t monitored.
						</FieldDescription>
					</FieldContent>
				</Field>
			</RadioGroup>
			<AlertRegion>
				{scope === "SELECTED" && unlistedCount > 0 && (
					<Alert variant="warning">
						<TriangleAlertIcon aria-hidden="true" />
						<AlertTitle>
							{unlistedCount === 1
								? "1 previously selected project isn’t selected now"
								: `${unlistedCount} previously selected projects aren’t selected now`}
						</AlertTitle>
						<AlertDescription>
							Search or browse other pages. Previously selected projects are selected again when
							they appear. Projects this token can’t read won’t appear.
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{scope === "SELECTED" && (
				<ProjectChoiceList
					selectedIds={selectedIds}
					onSelectedChange={onSelectedChange}
					choices={choices}
					onSearch={onSearch}
					onPreviousPage={onPreviousPage}
					onNextPage={onNextPage}
				/>
			)}
		</FieldSet>
	);
}

function ProjectChoiceList({
	selectedIds,
	onSelectedChange,
	...list
}: Omit<ProjectScopeFieldProps, "scope" | "onScopeChange" | "unlistedCount">) {
	const count = selectedIds.length;

	return (
		<PagedChoiceList
			noun="project"
			selection={
				count === 0
					? "Choose at least one project, or monitor all projects."
					: `${count} ${count === 1 ? "project" : "projects"} selected`
			}
			errorTitle="Couldn’t load the group’s projects"
			{...list}
		>
			{(projects) => (
				<FieldGroup aria-label="Projects" role="group" className="gap-3">
					{projects.map((project) => (
						<Field key={project.id} orientation="horizontal">
							<Checkbox
								checked={selectedIds.includes(project.id)}
								onCheckedChange={(checked) => onSelectedChange(project.id, checked)}
							/>
							<FieldContent className="min-w-0">
								<FieldLabel>{project.name}</FieldLabel>
								<FieldDescription>
									<span className="break-all">{project.fullPath}</span>
								</FieldDescription>
							</FieldContent>
						</Field>
					))}
				</FieldGroup>
			)}
		</PagedChoiceList>
	);
}
