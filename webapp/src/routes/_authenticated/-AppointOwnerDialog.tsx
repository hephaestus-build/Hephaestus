import {
	AppointOwnerDialog as Dialog,
	type AppointOwnerDialogProps,
} from "@/modules/organizations/workspaces/AppointOwnerDialog";
import { candidateLabels } from "@/modules/organizations/workspaces/candidate-labels";

export default function AppointOwnerDialog(props: Omit<AppointOwnerDialogProps, "identityLabels">) {
	return <Dialog {...props} identityLabels={candidateLabels} />;
}
