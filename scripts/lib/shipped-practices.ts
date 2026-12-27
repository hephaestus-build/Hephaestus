import { existsSync, readFileSync } from "node:fs";
import { practiceIndex, practiceText } from "./practice-folders.ts";

const resources = new URL("../../server/application/src/main/resources/", import.meta.url);
const read = (path: string) => readFileSync(new URL(path, resources), "utf8");
const index = practiceIndex(read("practices/catalog.yaml"));
export const shippedPractices = {
	groups: index.groups.map((group) => ({
		...group,
		practices: group.practices.map(({ slug }) => {
			const folder = `practices/${group.slug}/${slug}`;
			const optional = (name: string) =>
				existsSync(new URL(`${folder}/${name}`, resources)) ? `${folder}/${name}` : undefined;
			return {
				...practiceText(group.slug, slug, read(`${folder}/practice.md`)),
				guideResource: optional("guide.md"),
				scriptResource: optional("script.ts"),
			};
		}),
	})),
};
