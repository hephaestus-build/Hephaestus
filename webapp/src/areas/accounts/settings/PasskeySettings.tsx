import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/areas/accounts/auth/ConfirmAccessDialog";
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
