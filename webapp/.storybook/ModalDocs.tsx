import {
	AnchorMdx,
	ArgTypes,
	Description,
	DocsContext,
	Heading,
	Subtitle,
	Title,
} from "@storybook/addon-docs/blocks";
import { useContext } from "react";

export default function ModalDocs() {
	const { componentStories } = useContext(DocsContext);
	const stories: { id: string; name: string; moduleExport: unknown }[] = componentStories().filter(
		(story) => story.tags.includes("autodocs"),
	);

	return (
		<>
			<Title />
			<Subtitle />
			<Description of="meta" />
			<Heading>Examples</Heading>
			<p>Some examples open a dialog on load. Choose one to try it in Canvas.</p>
			<ul>
				{stories.map((story) => (
					<li key={story.id}>
						<AnchorMdx target="_top" href={`?path=/story/${story.id}`}>
							{story.name}
						</AnchorMdx>
						<Description of={story.moduleExport} />
					</li>
				))}
			</ul>
			<ArgTypes />
		</>
	);
}
