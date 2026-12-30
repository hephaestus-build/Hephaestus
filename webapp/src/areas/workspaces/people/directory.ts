import type { AccountRef, Person, VisibleReference, WorkPlace } from "@/api/types.gen";
import type { PeoplePlace } from "@/integrations/places/people";
import { byProvider, displayHost } from "@/integrations/registry";
import { asDate, formatDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import type { DirectoryData, DirectoryEntry } from "./PeopleDirectory";

export interface PlaceList {
	tools: readonly {
		key: string;
		placeKinds: readonly { code: string; roles: readonly { code: string; name: string }[] }[];
	}[];
	places: readonly Pick<
		WorkPlace,
		"key" | "tool" | "kind" | "parentKey" | "membersVisible" | "reference"
	>[];
}
interface PersonRow extends Pick<Person, "key" | "name" | "avatarUrl"> {
	membership?: Pick<NonNullable<Person["membership"]>, "role"> | null;
	member?: Pick<AccountRef, "id">;
	accounts: readonly {
		key: string;
		reference: VisibleReference;
		automated: boolean;
		places: readonly {
			placeKey: string;
			role?: string | null;
			origin?: string | null;
			grantedBy?: string | null;
			expiresAt?: Date | null;
		}[];
	}[];
}

function visiblePlaces({ places }: PlaceList) {
	const nodes = new Map<string, PeoplePlace>();
	for (const { key, kind: placeKind, tool: toolKey, reference, membersVisible } of places) {
		if (toolKey !== reference.origin.provider || !isAvailableReference(reference)) {
			continue;
		}
		const tool = byProvider.get(toolKey);
		const kind = placeKind ?? tool?.people?.connectionKind;
		if (!tool || kind === undefined) {
			continue;
		}
		const view = tool.people?.places.get(kind);
		if (!view) {
			continue;
		}
		nodes.set(key, {
			key,
			kind,
			membersVisible,
			tool,
			icon: view.icon,
			avatarUrl: reference.avatarUrl,
			name:
				firstNonBlank(
					reference.title,
					reference.nativeLabel,
					reference.path,
					reference.origin.name,
				) ?? view.name,
			href: address(reference.url)?.href,
			children: [],
			members: [],
		});
	}
	const roots: PeoplePlace[] = [];
	for (const { key, parentKey } of places) {
		const place = nodes.get(key);
		if (!place) {
			continue;
		}
		const parent = parentKey == null ? undefined : nodes.get(parentKey);
		if (parent && parent.tool === place.tool) {
			parent.children.push(place);
		} else {
			place.mark = place.tool.mark;
			roots.push(place);
		}
	}
	return { nodes, roots };
}

export function directoryData(
	list: PlaceList,
	rows: readonly PersonRow[],
	readerId?: string,
): DirectoryData {
	const { nodes, roots } = visiblePlaces(list);
	const people: DirectoryEntry[] = [];
	for (const { key, member, accounts, name, avatarUrl, membership } of rows) {
		// A direct link reads one person without the directory filters.
		if (accounts.some((account) => account.automated)) {
			continue;
		}
		const available = accounts.filter(({ reference }) => isAvailableReference(reference));
		if (!member && available.length === 0) {
			continue;
		}
		const entry: DirectoryEntry = {
			id: key,
			accountId: member?.id,
			workspaceRole: member && membership?.role,
			isYou: readerId !== undefined && member?.id === readerId,
			avatarUrl,
			name: firstNonBlank(name.trim()) ?? (member ? "Unnamed member" : "Unnamed account"),
			accounts: [],
		};
		for (const account of available) {
			const { reference } = account;
			const tool = byProvider.get(reference.origin.provider);
			if (!tool) {
				continue;
			}
			const keys: string[] = [];
			for (const fact of account.places) {
				const place = nodes.get(fact.placeKey);
				if (place?.membersVisible !== true || place.tool !== tool) {
					continue;
				}
				const kind = list.tools
					.find((t) => t.key === tool.provider)
					?.placeKinds.find((t) => t.code === place.kind);
				const from = fact.grantedBy == null ? undefined : nodes.get(fact.grantedBy);
				const expiry = asDate(fact.expiresAt);
				place.members.push({
					person: key,
					roleName: kind?.roles.find((role) => role.code === fact.role)?.name,
					origin: fact.origin ?? undefined,
					from: from?.membersVisible === true && from.tool === tool ? from.name : undefined,
					expiresAt: expiry && formatDate(expiry),
				});
				keys.push(place.key);
			}
			entry.accounts.push({
				key: account.key,
				tool,
				login: firstNonBlank(reference.nativeLabel, reference.title) ?? tool.name,
				host: displayHost(tool.provider, reference.origin.host),
				href: address(reference.url)?.href,
				places: keys,
			});
		}
		people.push(entry);
	}
	return { places: roots, people };
}
