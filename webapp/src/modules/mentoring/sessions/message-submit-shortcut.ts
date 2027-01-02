import { useMediaQuery } from "@/lib/hooks/use-media-query";

/** On touch screens Enter starts a new line. A hardware keyboard can still send with Ctrl or Command. */
export function useMessageSubmitShortcut() {
	return useMediaQuery("(pointer: coarse)") ? "mod+enter" : "enter";
}
