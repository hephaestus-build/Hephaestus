import {
	AddEntriesDialog,
	type AddEntriesDialogProps,
} from "@/areas/context/connections/admin/integrations/AddEntriesDialog";
import { OUTLINE_COLLECTION_READERS } from "@/areas/context/connections/admin/integrations/outline/outline-collection-readers";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";

export function AddCollectionDialog(props: AddEntriesDialogProps) {
	return (
		<AddEntriesDialog
			{...props}
			noun={{ one: "collection", many: "collections" }}
			tool="Outline"
			description={
				<>
					<p>Select the Outline collections to sync.</p>
					<p>{OUTLINE_COLLECTION_READERS}</p>
					<p>
						When a document in another collection changes, Outline still sends Hephaestus the
						complete document. Hephaestus keeps only the event, the IDs and the times.
					</p>
				</>
			}
			emptyDescription={
				<>
					This list shows collections the API key can access that you haven’t added yet. To grant
					access, open the collection in Outline, select <strong>Members</strong> and add the owner
					of the API key. Then reopen this dialog.
				</>
			}
			renderIcon={({ name }) => <OutlineCollectionIcon name={name} />}
		/>
	);
}
