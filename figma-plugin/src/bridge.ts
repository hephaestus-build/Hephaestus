/**
 * Only Figma's host ancestors can drive the panel. Desktop 126.12.8 sends from the top frame, above the panel's parent.
 */
export function isHostFrame(source: MessageEventSource | null, panel: Window): boolean {
	const { top } = panel;
	if (source === null || source === panel || top === null) {
		return false;
	}
	let frame = panel;
	while (frame !== top) {
		const ancestor = frame.parent;
		if (source === ancestor) {
			return true;
		}
		if (ancestor === frame) {
			return false;
		}
		frame = ancestor;
	}
	return false;
}
