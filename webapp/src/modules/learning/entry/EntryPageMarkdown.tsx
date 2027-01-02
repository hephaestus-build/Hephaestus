import { cn } from "cn";

import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
	type UntrustedMarkdownImage,
} from "@/components/patterns/content/UntrustedMarkdown";

import { PRACTICE_VISUAL_WIDTH, PracticeVisual } from "@/modules/learning/entry/PracticeVisual";

export interface EntryPageMarkdownProps {
	/** The page of a competency or a practice, in Markdown. */
	page: string;
	/** The SVG pictures that the page shows by file name. */
	pictures: readonly { fileName: string; svg: string }[];
	/** The level of the page's own headings, one below the label it sits under. */
	headingLevel?: 2 | 3 | 4 | 5;
}

/**
 * The page of a competency or a practice, in the same restricted Markdown as feedback. The one image
 * form it draws is a picture of its own, `![description](<file name>)`, as a themed picture named by
 * its description. Any other image source, and a file name that the page does not carry, draws
 * nothing, so the page loads nothing from elsewhere.
 */
export function EntryPageMarkdown({ page, pictures, headingLevel = 4 }: EntryPageMarkdownProps) {
	const renderPicture = ({ src, alt }: UntrustedMarkdownImage) => {
		const picture = pictures.find(({ fileName }) => fileName === src);
		return picture === undefined ? null : (
			<figure>
				<PracticeVisual svg={picture.svg} alt={alt} className={PRACTICE_VISUAL_WIDTH} />
			</figure>
		);
	};
	return (
		// A picture takes the paragraphs' `my-2`: an SVG draws to its canvas edges and has no margin.
		<div
			className={cn(
				UNTRUSTED_MARKDOWN_PROSE,
				"max-w-2xl text-sm text-pretty prose-figure:my-2 [&_ul>li]:marker:text-muted-foreground",
			)}
		>
			<UntrustedMarkdown renderImage={renderPicture} headingLevel={headingLevel} authored>
				{page}
			</UntrustedMarkdown>
		</div>
	);
}
