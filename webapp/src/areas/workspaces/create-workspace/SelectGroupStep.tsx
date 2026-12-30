import { cn } from "cn";
import type { GitLabGroup } from "@/api/types.gen";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { AccountRef } from "@/integrations/items/AccountRef";
import { hasText } from "@/lib/text";

import { PagedChoiceList, type PagedChoiceListProps } from "./PagedChoiceList";
import { useWizard } from "./wizard-context";

/**
 * The step's message when the token reads no groups, in place of the list. The wizard shows it in a
 * live region that is mounted before the step, so it is announced after the step's heading.
 */
export function NoGroupsFound() {
	return (
		<p className="py-4 text-center text-sm text-muted-foreground">
			No groups found. The token may be missing a required scope, or you are not a member of any
			group.
		</p>
	);
}

export type SelectGroupStepProps = Pick<
	PagedChoiceListProps<GitLabGroup>,
	"choices" | "onSearch" | "onPreviousPage" | "onNextPage"
>;

/** The groups that the token can read, a page at a time. A chosen group stays chosen on another page. */
export function SelectGroupStep(props: SelectGroupStepProps) {
	const { state, dispatch } = useWizard();
	const chosen = state.selectedGroup;

	return (
		<PagedChoiceList
			noun="group"
			selection={
				chosen === null ? (
					"Choose a group."
				) : (
					<>
						Selected: <AccountRef provider="GITLAB" kind="group" name={chosen.fullPath} />
					</>
				)
			}
			errorTitle="We could not load your groups"
			{...props}
		>
			{(groups) => {
				const shown = groups.find(({ id }) => id === chosen?.id);
				return (
					<RadioGroup
						// `null` and not an unknown value: Tab then still reaches the first radio.
						value={shown === undefined ? null : String(shown.id)}
						onValueChange={(value) => {
							const group = groups.find(({ id }) => String(id) === value);
							if (group) {
								dispatch({ type: "SELECT_GROUP", group });
							}
						}}
						className="max-h-64 divide-y overflow-y-auto rounded-lg border"
						aria-label="Available GitLab groups"
					>
						{groups.map((group) => (
							<GroupItem key={group.id} group={group} isSelected={group === shown} />
						))}
					</RadioGroup>
				);
			}}
		</PagedChoiceList>
	);
}

function GroupItem({ group, isSelected }: { group: GitLabGroup; isSelected: boolean }) {
	const inputId = `group-${group.id}`;
	return (
		<label
			htmlFor={inputId}
			className={cn(
				"flex cursor-pointer items-center gap-3 px-3 py-2.5 transition-colors hover:bg-muted/50",
				isSelected && "bg-muted",
			)}
		>
			<RadioGroupItem id={inputId} value={String(group.id)} />
			<Avatar className="size-7 rounded-md">
				{hasText(group.avatarUrl) && <AvatarImage src={group.avatarUrl} alt={group.name} />}
				<AvatarFallback className="rounded-md bg-muted text-xs">
					{group.name.slice(0, 2).toUpperCase()}
				</AvatarFallback>
			</Avatar>
			<div className="flex min-w-0 flex-1 flex-col">
				<span className="truncate text-sm font-medium">{group.name}</span>
				<AccountRef
					provider="GITLAB"
					kind="group"
					name={group.fullPath}
					className="text-xs text-muted-foreground"
				/>
			</div>
			{hasText(group.visibility) && (
				<Badge variant="outline" size="xs" className="shrink-0">
					{group.visibility}
				</Badge>
			)}
		</label>
	);
}
