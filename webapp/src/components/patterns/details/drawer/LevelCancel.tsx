import { Button } from "@/components/ui/button";
import { DrawerClose } from "@/components/ui/drawer";

/**
 * Leaves an editor level without saving. It is a `DrawerClose`, so it takes the same way out as the
 * control in the header. The prompt of `useUnsavedChanges` protects the draft, not this button.
 */
export function LevelCancel() {
	return <DrawerClose render={<Button type="button" variant="outline" />}>Cancel</DrawerClose>;
}
