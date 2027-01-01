import type { ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import { Surface } from "@/integrations/outline/components/Surface";
import { parts, type PartName } from "./parts";
import styles from "./Catalogue.module.css";

export function Sample({ name, children }: { name: PartName; children: ReactNode }) {
	if (
		name === "Surface" ||
		name === "Brand" ||
		name === "DocumentExcerpt" ||
		name === "Preview" ||
		name === "Evidence"
	) {
		return <div className={styles.sample}>{children}</div>;
	}
	return <Surface register="native">{children}</Surface>;
}
export function PartStage({ name, children }: { name: PartName; children: ReactNode }) {
	const part = parts[name];
	return (
		<div className={styles.stage}>
			<Sample name={name}>{children}</Sample>
			<p>
				<InlineLink external href={part.source} tone="prose">
					View source
				</InlineLink>
				{name === "Comment" && (
					<>
						{" · "}
						<InlineLink external href={parts.CommentDraft.source} tone="prose">
							Composer
						</InlineLink>
						{" · "}
						<InlineLink external href={parts.CommentDrawer.source} tone="prose">
							Drawer
						</InlineLink>
					</>
				)}
				{name === "DocumentCard" && (
					<>
						{" · "}
						<InlineLink external href={parts.DocumentPreview.source} tone="prose">
							Preview
						</InlineLink>
					</>
				)}
				{name === "Highlight" && (
					<>
						{" · "}
						<InlineLink external href={parts.SearchHighlight.source} tone="prose">
							Search term
						</InlineLink>
					</>
				)}
				{name === "Placeholder" && (
					<>
						{" · "}
						<InlineLink external href={parts.PlaceholderText.source} tone="prose">
							Loading text
						</InlineLink>
					</>
				)}
			</p>
		</div>
	);
}
