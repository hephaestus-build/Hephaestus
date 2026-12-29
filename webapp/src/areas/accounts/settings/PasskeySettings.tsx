import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { PasskeySection, type PasskeySectionProps } from "./PasskeySection";

export function PasskeySettings({
	section,
	confirmation,
}: {
	section: PasskeySectionProps;
	confirmation: ConfirmAccessDialogProps;
}) {
	return (
		<>
			<PasskeySection {...section} />
			<ConfirmAccessDialog {...confirmation} />
		</>
	);
}
