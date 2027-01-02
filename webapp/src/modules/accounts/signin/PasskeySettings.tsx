import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { PasskeySection, type PasskeySectionProps } from "./PasskeySection";

export function PasskeySettings({
	section,
	level,
	confirmation,
}: {
	section: PasskeySectionProps;
	/** `page` for a section of an admin page. */
	level?: PasskeySectionProps["level"];
	confirmation: ConfirmAccessDialogProps;
}) {
	return (
		<>
			<PasskeySection {...section} level={level} />
			<ConfirmAccessDialog {...confirmation} />
		</>
	);
}
