import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { PasskeySection, type PasskeySectionProps } from "./PasskeySection";

export function PasskeySettings({
	section,
	look,
	confirmation,
}: {
	section: PasskeySectionProps;
	/** `page` for a section of an admin page. */
	look?: PasskeySectionProps["look"];
	confirmation: ConfirmAccessDialogProps;
}) {
	return (
		<>
			<PasskeySection {...section} look={look} />
			<ConfirmAccessDialog {...confirmation} />
		</>
	);
}
