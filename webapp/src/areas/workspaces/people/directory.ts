import type { AccountRef, VisibleReference } from "@/api/types.gen";
import type { PeoplePlace } from "@/integrations/places/people";
import { byProvider, displayHost } from "@/integrations/registry";
import { asDate, formatDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import type { DirectoryData, DirectoryEntry } from "./PeopleDirectory";

interface PlaceList {
	tools: readonly {
		provider: string;
		placeKinds: readonly { code: string; roles: readonly { code: string; name: string }[] }[];
	}[];
	places: readonly {
		key: string;
		parentKey?: string | null;
		kind?: string | null;
		reference: VisibleReference;
		peopleVisible: boolean;
	}[];
}
interface PersonRow {
	key: string;
	member?: (Pick<AccountRef, "id" | "avatarUrl"> & { displayName?: string | null }) | null;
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
	for (const { key, kind, reference, peopleVisible } of places) {
		if (!peopleVisible || kind == null || !isAvailableReference(reference)) {
			continue;
		}
		const tool = byProvider.get(reference.origin.provider);
		const view = tool?.people?.places.get(kind);
		if (!tool || !view) {
			continue;
		}
		nodes.set(key, {
			key,
			kind,
			tool,
			icon: view.icon,
			avatarUrl: reference.avatarUrl,
			name: firstNonBlank(reference.title, reference.nativeLabel, reference.path) ?? view.name,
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
	for (const { key, member, accounts } of rows) {
		const available = accounts.filter(({ reference }) => isAvailableReference(reference));
		const primary = available[0]?.reference;
		if (!member && !primary) {
			continue;
		}
		const entry: DirectoryEntry = {
			id: key,
			accountId: member?.id,
			isYou: readerId !== undefined && member?.id === readerId,
			avatarUrl: member?.avatarUrl ?? primary?.avatarUrl,
			name:
				firstNonBlank(member?.displayName, primary?.title, primary?.nativeLabel) ??
				(member ? "Unnamed member" : "Unnamed account"),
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
				if (!place || place.tool !== tool) {
					continue;
				}
				const kind = list.tools
					.find((t) => t.provider === tool.provider)
					?.placeKinds.find((t) => t.code === place.kind);
				const from = fact.grantedBy == null ? undefined : nodes.get(fact.grantedBy);
				const expiry = asDate(fact.expiresAt);
				place.members.push({
					person: key,
					roleName: kind?.roles.find((role) => role.code === fact.role)?.name,
					origin: fact.origin ?? undefined,
					from: from?.tool === tool ? from.name : undefined,
					expiresAt: expiry && formatDate(expiry),
				});
				keys.push(place.key);
			}
			entry.accounts.push({
				key: account.key,
				tool,
				login: firstNonBlank(reference.nativeLabel, reference.title) ?? tool.name,
				host: displayHost(tool.provider, reference.origin.host),
				automated: account.automated,
				href: address(reference.url)?.href,
				places: keys,
			});
		}
		people.push(entry);
	}
	return { places: roots, people };
}
