import { expect, it } from "vitest";

import { findSettings } from "@/areas/accounts/account/settings/find-settings";

import { searchableSettings } from "./searchable-settings";

it.each([
	["gitlab", "Connected accounts"],
	["merge request", "Comments on your work"],
	["slack", "Slack messages"],
	["channels", "Slack messages"],
])("finds by the words of a tool: “%s”", (query, label) => {
	expect(findSettings(query, searchableSettings).map((found) => found.label)).toContain(label);
});
