import { candidateLabels } from "@/domain/items/candidate-labels";
import {
	AppointOwnerDialog as Dialog,
	type AppointOwnerDialogProps,
} from "@/modules/organizations/workspaces/AppointOwnerDialog";

export default function AppointOwnerDialog(props: Omit<AppointOwnerDialogProps, "identityLabels">) {
	return <Dialog {...props} identityLabels={candidateLabels} />;
}
