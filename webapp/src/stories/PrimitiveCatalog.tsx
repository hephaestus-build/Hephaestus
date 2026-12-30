import { Catalog } from "./Catalog";
import { GuideHeader } from "./GuideHeader";
import { groups } from "./primitive-groups";
import { previews } from "./PrimitivePreviews";
import { reviewIds } from "./review-ids";
import { primitiveDocs, primitiveFile } from "./story-groups";

/** The live library. Activate a control in place or open its heading for the complete examples. */
export function PrimitiveCatalog({ exportsByFile }: { exportsByFile?: Record<string, string[]> }) {
	const library = groups.map(({ name, hint, parts }) => ({
		name,
		hint,
		parts: parts.map((part) => {
			const file = primitiveFile(part);
			const id = reviewIds[file];
			if (id === undefined) {
				throw new Error(`Missing review ID for ${file}`);
			}
			return {
				id,
				name: part,
				href: primitiveDocs(file),
				sample: previews[part],
				exports: exportsByFile?.[file],
			};
		}),
	}));
	return (
		<Catalog
			groups={library}
			header={<GuideHeader page="library" />}
			searchLabel="Find a primitive"
		/>
	);
}
