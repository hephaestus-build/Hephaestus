import type { AccountRef, Person, PersonAccount, PersonAutomatedBy } from "@/api/types.gen";
import type { LibraryAdapter } from "@/domain/integrations/contract/define-integration";
import { byProvider } from "@/domain/integrations/registry";
import { structuresOf } from "@/domain/integrations/structure-tree";
import { displayHost } from "@/domain/integrations/tools";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import {
	allStructures,
	type MembershipFact,
	type Structure,
	type StructurePart,
} from "@/domain/people/structure";
import { asDate, formatDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { firstNonBlank } from "@/lib/text";

export interface DirectoryEntry {
	id: string;
	name: string;
	avatarUrl?: string;
	accountId?: string;
	workspaceRole?: string;
	isYou?: boolean;
	/** Only workspace and instance admins get it. */
	hidden?: boolean;
	/** The connected tools in which this member has not connected an account. Only they and workspace admins get it. */
	toConnect?: { tool: LibraryAdapter; host?: string }[];
	accounts: {
		key: string;
		tool: LibraryAdapter;
		login: string;
		host?: string;
		href?: string;
		structures: string[];
		automated: boolean;
		automatedBy?: PersonAutomatedBy;
	}[];
}
export interface DirectoryData {
	structures: Structure[];
	people: DirectoryEntry[];
}

/** What one connected tool says about its own structure: the answers of its lists. */
export interface ToolStructure {
	tool: LibraryAdapter;
	parts: readonly StructurePart[];
}
interface PersonRow extends Pick<Person, "key" | "name" | "avatarUrl" | "hidden" | "links"> {
	/** Only workspace admins get it. */
	membership?: { role: string } | null;
	member?: Pick<AccountRef, "id">;
	accounts: readonly Pick<PersonAccount, "key" | "reference" | "automated" | "automatedBy">[];
}

export function structureTrees(structures: readonly ToolStructure[]): Structure[] {
	return structures.flatMap(({ tool, parts }) => structuresOf(tool, parts));
}

/**
 * The people with where each tool says that they belong. An earlier fact about one account in one
 * organization, team or group wins: the members of the chosen one come first, because only they
 * hold inherited memberships.
 */
export function directoryData(
	structures: readonly ToolStructure[],
	rows: readonly PersonRow[],
	memberships: readonly MembershipFact[] = [],
	readerId?: string,
	/** A workspace admin reads an automated account too, to count it as a person again. */
	admin = false,
): DirectoryData {
	const roots = structureTrees(structures);
	const nodes = new Map(allStructures(roots).map((node) => [node.key, node]));
	const facts = new Map<string, MembershipFact[]>();
	const seen = new Set<string>();
	for (const fact of memberships) {
		const id = JSON.stringify([fact.account, fact.in]);
		if (!seen.has(id)) {
			seen.add(id);
			facts.set(fact.account, [...(facts.get(fact.account) ?? []), fact]);
		}
	}
	const people: DirectoryEntry[] = [];
	for (const { key, member, accounts, name, avatarUrl, membership, hidden, links } of rows) {
		// A direct link reads one person without the directory filters.
		if (!admin && accounts.some((account) => account.automated)) {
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
			hidden,
			name: firstNonBlank(name.trim()) ?? (member ? "Unnamed member" : "Unnamed account"),
			toConnect: links?.flatMap(({ linked, tool: provider, server }) => {
				const tool = byProvider.get(provider);
				return linked || !tool ? [] : [{ tool, host: displayHost(provider, server) }];
			}),
			accounts: [],
		};
		for (const account of available) {
			const { reference } = account;
			const tool = byProvider.get(reference.origin.provider);
			if (!tool) {
				continue;
			}
			const keys: string[] = [];
			for (const fact of facts.get(account.key) ?? []) {
				const structure = nodes.get(fact.in);
				if (structure?.membersVisible !== true || structure.tool !== tool) {
					continue;
				}
				const from = fact.from === undefined ? undefined : nodes.get(fact.from);
				const expiry = asDate(fact.expiresAt);
				structure.members.push({
					person: key,
					roleName: fact.roleName,
					origin: fact.origin,
					from: from?.membersVisible === true && from.tool === tool ? from.name : undefined,
					expiresAt: expiry && formatDate(expiry),
				});
				keys.push(structure.key);
			}
			entry.accounts.push({
				key: account.key,
				tool,
				login: firstNonBlank(reference.nativeLabel, reference.title) ?? tool.name,
				host: displayHost(tool.provider, reference.origin.host),
				href: address(reference.url)?.href,
				structures: keys,
				automated: account.automated,
				automatedBy: account.automatedBy,
			});
		}
		people.push(entry);
	}
	return { structures: roots, people };
}
