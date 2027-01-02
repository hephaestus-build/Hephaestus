import {
	AppointOwnerDialog as Dialog,
	type AppointOwnerDialogProps,
} from "@/areas/organizations/workspaces/admin/workspaces/AppointOwnerDialog";
import { candidateLabels } from "@/domain/items/candidate-labels";

export default function AppointOwnerDialog(props: Omit<AppointOwnerDialogProps, "identityLabels">) {
	return <Dialog {...props} identityLabels={candidateLabels} />;
}
