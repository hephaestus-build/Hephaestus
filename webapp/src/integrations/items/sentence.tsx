import { ItemReference, ItemScope, refProps } from "./ItemReference";
import { planSentence, type SentencePart } from "./phrasing";
import { RefGroup } from "./RefGroup";

export {
	activity,
	article,
	count,
	group,
	mention,
	sentence,
	waitingFor,
	writeSentence,
	type SentencePart,
} from "./phrasing";
export { refText } from "./ladder";

export interface SentenceProps {
	parts: readonly SentencePart[];
	/** Use plain tokens inside another control. */
	interactive?: boolean;
}

/** Compose once. Pass the same parts to writeSentence for a tab title, toast or export. */
export function Sentence({ parts, interactive = true }: SentenceProps) {
	const { items, stream } = planSentence(parts);
	return (
		<ItemScope items={items}>
			{stream.map((part, index) => {
				if (typeof part === "string") {
					return part;
				}
				if (part.type === "group") {
					return <RefGroup key={index} {...part.props} interactive={interactive} />;
				}
				const props = refProps(part.to, part.level ?? "short", part.facts);
				return props && <ItemReference key={index} {...props} interactive={interactive} />;
			})}
		</ItemScope>
	);
}
