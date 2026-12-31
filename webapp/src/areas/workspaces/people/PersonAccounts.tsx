import type { PersonAutomatedBy } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import type { DirectoryEntry } from "./PeopleDirectory";

export interface PersonAccountsProps {
	accounts: DirectoryEntry["accounts"];
	/** The key of the account whose change is out. No other change starts before it is done. */
	pending?: string;
	onChange: (accountKey: string, automated: boolean) => void;
}

function statusOf(tool: string, automated: boolean, by?: PersonAutomatedBy) {
	if (!automated) {
		return "Counts as a person";
	}
	return by === "TOOL" ? `${tool} says that this account is automated` : "Counts as automation";
}

/**
 * For workspace admins: whether each account of a person counts as a person or as automation. An
 * account that its own tool calls automated has no action.
 */
export function PersonAccounts({ accounts, pending, onChange }: PersonAccountsProps) {
	if (accounts.length === 0) {
		return null;
	}
	return (
		<ul aria-label="How accounts count" className="space-y-1 text-sm">
			{accounts.map(({ key, tool, login, host, automated, automatedBy }) => {
				const action = automated ? "Count as a person" : "Treat as automation";
				return (
					<li key={key} className="flex flex-wrap items-center gap-x-2">
						<tool.mark aria-hidden size={14} className="shrink-0" />
						<span className="min-w-0 wrap-anywhere">
							<span className="sr-only">{tool.name} </span>
							{login}
							{host !== undefined && ` on ${host}`}
						</span>
						<span className="text-muted-foreground">
							{statusOf(tool.name, automated, automatedBy)}
						</span>
						{automatedBy !== "TOOL" && (
							<Button
								variant="link"
								size="inline"
								pending={pending === key}
								disabled={pending !== undefined}
								focusableWhenDisabled
								aria-label={`${action}: ${tool.name} ${login}`}
								onClick={() => onChange(key, !automated)}
							>
								{action}
							</Button>
						)}
					</li>
				);
			})}
		</ul>
	);
}
