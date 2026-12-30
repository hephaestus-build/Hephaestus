import { BookOpenIcon } from "lucide-react";
import type { PeopleAdapter, PeoplePlaceView } from "@/integrations/places/people";
import { Mark } from "./components/Mark";

export const people: PeopleAdapter = {
	places: new Map<string, PeoplePlaceView>([
		[
			"WORKSPACE",
			{
				name: "Workspace",
				icon: Mark,
				children: "Collections",
				columns: [],
			},
		],
		["COLLECTION", { name: "Collection", icon: BookOpenIcon, columns: [] }],
	]),
};
