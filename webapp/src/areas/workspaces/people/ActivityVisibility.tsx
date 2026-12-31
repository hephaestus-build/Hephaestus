import { Button } from "@/components/ui/button";

export interface ActivityVisibilityProps {
	/** The name of the team, group or person. It names the button. */
	name: string;
	hidden: boolean;
	pending?: boolean;
	onChange: (hidden: boolean) => void;
}

/** For workspace admins: whether a team, a group or a person appears in workspace activity, and the way back. */
export function ActivityVisibility({
	name,
	hidden,
	pending = false,
	onChange,
}: ActivityVisibilityProps) {
	return (
		<div className="flex flex-wrap items-center gap-x-2 text-sm text-muted-foreground">
			<span>{hidden ? "Hidden from workspace activity" : "Shown in workspace activity"}</span>
			<Button
				variant="link"
				size="inline"
				pending={pending}
				aria-label={
					hidden ? `Show ${name} in workspace activity` : `Hide ${name} from workspace activity`
				}
				data-agent-confirm={`Hides or shows ${name} in workspace activity.`}
				onClick={() => onChange(!hidden)}
			>
				{hidden ? "Show" : "Hide"}
			</Button>
		</div>
	);
}
