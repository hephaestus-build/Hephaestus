import { refProps, type RefProps } from "@/integrations/items/ItemReference";
import { samples } from "@/stories/integrations/ladder-examples";

export function messageReference(level: "short" | "rich" | "preview" | "evidence"): RefProps {
	const message = samples.find((sample) => sample.prefix === "SL");
	const props = message && refProps(message.to, level, message.facts);
	if (!props) {
		throw new Error(`The Slack message does not support a ${level} reference.`);
	}
	return props;
}
