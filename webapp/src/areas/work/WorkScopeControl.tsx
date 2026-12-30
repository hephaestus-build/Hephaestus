import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";

import type { PageView } from "@/lib/commands/navigation-entry";

export interface WorkScopeControlProps {
	scope: PageView;
	onScopeChange: (scope: PageView) => void;
}

/**
 * Switch Work between your own work and the work of everybody in the workspace. The page keeps
 * its period when the scope changes.
 */
export function WorkScopeControl({ scope, onScopeChange }: WorkScopeControlProps) {
	return (
		<SegmentedControl<PageView>
			aria-label="Whose work"
			value={scope}
			onValueChange={(next) => {
				if (next !== null) {
					onScopeChange(next);
				}
			}}
		>
			<SegmentedControlItem value="yours">Yours</SegmentedControlItem>
			<SegmentedControlItem value="workspace">Workspace</SegmentedControlItem>
		</SegmentedControl>
	);
}
