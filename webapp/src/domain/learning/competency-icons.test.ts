import { Folder, Rocket } from "lucide-react";
import { describe, expect, it } from "vitest";

import { iconLabel, pickedGroupIcon } from "./competency-icons";

describe("groupIcons", () => {
	it("keeps the icon that an admin picked", () => {
		expect(pickedGroupIcon("Rocket")).toBe(Rocket);
		expect(pickedGroupIcon("NotAnIcon")).toBe(Folder);
	});

	it("turns icon identifiers into human labels", () => {
		expect(iconLabel("MessageSquareReply")).toBe("Message square reply");
	});
});
