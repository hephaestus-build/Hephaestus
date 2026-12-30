import { HashIcon } from "lucide-react";
import type { PeopleAdapter, PeoplePlaceView } from "@/integrations/places/people";
import { Mark } from "./components/Mark";

export const people: PeopleAdapter = {
	connectionKind: "WORKSPACE",
	places: new Map<string, PeoplePlaceView>([
		[
			"WORKSPACE",
			{
				name: "Workspace",
				icon: Mark,
				children: "Channels",
				columns: [],
			},
		],
		["CHANNEL", { name: "Channel", icon: HashIcon, columns: [] }],
	]),
};
