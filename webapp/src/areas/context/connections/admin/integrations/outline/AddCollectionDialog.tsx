import {
	AddEntriesDialog,
	type AddEntriesDialogProps,
} from "@/areas/context/connections/admin/integrations/AddEntriesDialog";
import { collectionEntries } from "@/integrations/outline/connections/collection-entries";

export function AddCollectionDialog(props: AddEntriesDialogProps) {
	return <AddEntriesDialog {...props} {...collectionEntries} />;
}
