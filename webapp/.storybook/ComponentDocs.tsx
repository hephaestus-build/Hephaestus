import {
	Controls,
	Description,
	DocsContext,
	DocsPage,
	Primary,
	Stories,
	Title,
} from "@storybook/addon-docs/blocks";
import { useContext } from "react";

import { startCase } from "./component-name";

/** Keep the working example next to its controls. The rest of the page shows distinct uses. */
export default function ComponentDocs() {
	const { componentStories } = useContext(DocsContext);
	const title = componentStories()[0]?.title;
	if (title === undefined || !title.startsWith("ui/")) {
		return <DocsPage />;
	}
	return (
		<>
			<Title>{startCase(title.slice(3))}</Title>
			<Description of="meta" />
			<Primary />
			<details className="my-6 rounded-lg border px-4 py-3 text-sm">
				<summary className="cursor-pointer font-medium">Props and controls</summary>
				<Controls />
			</details>
			<Stories title="Examples" includePrimary={false} />
		</>
	);
}
