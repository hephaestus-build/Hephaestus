import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import type { PageView } from "@/domain/navigation/navigation-entry";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

// Each view mounts its own header. Keep focus on the same choice in the new header.
function ScopeItem({ value, children }: { value: PageView; children: string }) {
	const id = `work-scope-${value}`;
	return (
		<SegmentedControlItem value={value} id={id} ref={useFocusOnLeave(id)}>
			{children}
		</SegmentedControlItem>
	);
}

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
			<ScopeItem value="yours">Yours</ScopeItem>
			<ScopeItem value="workspace">Workspace</ScopeItem>
		</SegmentedControl>
	);
}
