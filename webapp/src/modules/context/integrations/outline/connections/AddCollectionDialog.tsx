import {
	AddEntriesDialog,
	type AddEntriesDialogProps,
} from "@/modules/context/connections/AddEntriesDialog";
import { collectionEntries } from "./collection-entries";

export function AddCollectionDialog(props: AddEntriesDialogProps) {
	return <AddEntriesDialog {...props} {...collectionEntries} />;
}
