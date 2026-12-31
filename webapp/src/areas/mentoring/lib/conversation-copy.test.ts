import { expect, it } from "vite-plus/test";

import { conversationLabel } from "./conversation-copy";

it("shows the fallback for a future code", () => {
	expect(
		conversationLabel({ code: "notice.future-code", text: "A new notice is available." }),
	).toBe("A new notice is available.");
});
