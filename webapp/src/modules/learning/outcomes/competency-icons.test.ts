import { Folder, Rocket } from "lucide-react";
import { describe, expect, it } from "vitest";

import { iconLabel, pickedGroupIcon } from "./competency-icons";

describe("groupIcons", () => {
	it("keeps the admin-set icon for the picker's preview", () => {
		expect(pickedGroupIcon("Rocket")).toBe(Rocket);
		expect(pickedGroupIcon("NotAnIcon")).toBe(Folder);
	});

	it("turns icon identifiers into human labels", () => {
		expect(iconLabel("MessageSquareReply")).toBe("Message square reply");
	});
});
