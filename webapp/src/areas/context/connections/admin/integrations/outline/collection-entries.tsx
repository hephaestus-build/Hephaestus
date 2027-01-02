import { Suspense } from "react";
import { setupForName } from "@/domain/integrations/setup";

const { source: tool, scope, scopeIcon: Icon } = setupForName("Outline");

/** Who can get content from a mirrored collection. Each place where an admin chooses collections says it. */
export const OUTLINE_COLLECTION_READERS = `Hephaestus uses a document in an answer only if it can confirm that the member's linked ${tool.name} account can read the collection.`;

/** The words and the icon of a collection, for the dialog that adds collections to a connection. */
export const collectionEntries = {
	noun: scope,
	tool: tool.name,
	description: (
		<>
			<p>Select the {tool.name} collections to sync.</p>
			<p>{OUTLINE_COLLECTION_READERS}</p>
			<p>
				When a document in another collection changes, {tool.name} still sends Hephaestus the
				complete document. Hephaestus keeps only the event, the IDs and the times.
			</p>
		</>
	),
	emptyDescription: (
		<>
			This list shows collections the API key can access that you haven’t added yet. To grant
			access, open the collection in {tool.name}, select <strong>Members</strong> and add the owner
			of the API key. Then reopen this dialog.
		</>
	),
	renderIcon: ({ name }: { name: string }) =>
		Icon && (
			<Suspense fallback={null}>
				<Icon name={name} />
			</Suspense>
		),
};
