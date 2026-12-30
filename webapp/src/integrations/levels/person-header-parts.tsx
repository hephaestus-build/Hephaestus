import { HistoryIcon, MapPinIcon, UnlinkIcon } from "lucide-react";
import type { ReactElement } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import type { LevelFactList } from "@/components/patterns/details/drawer/LevelFacts";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { StatusTooltip } from "@/components/practice-vocabulary/StatusTooltip";
import { PersonAvatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import { AccountRef } from "@/integrations/items/AccountRef";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { byProvider } from "@/integrations/registry";

import { levelMarkSkeleton } from "./level-mark";

/** One account of a person in a tool. */
export interface PersonAccount {
	/** The tool, by its provider code. It gives the mark. */
	provider: string;
	/** The account's name in the tool, such as a login or a handle. */
	name: string;
	/** Supply the host only to distinguish connections of the same tool. */
	host?: string;
	/** The account in the tool. */
	href?: string;
}

/** A team, group or other named organization that the person belongs to in a tool. */
export interface PersonPlace {
	name: string;
	/** A link to the place without content, such as a `DetailStackLink` to its level. */
	link?: ReactElement;
}

/** Who a person is, the same on a level and on a page. A person has no state and no standing. */
export interface PersonIdentity {
	name: string;
	avatarUrl?: string;
	/** The accounts in order of use. The header shows the first three. */
	accounts: readonly PersonAccount[];
	/** The memberships in order of use. The header names the first two. */
	places?: readonly PersonPlace[];
	/**
	 * The tools' own words for `places` when they are not memberships: "Repositories and channels".
	 */
	placesLabel?: string;
	lastEvent?: Date;
	/** The reader's own record. */
	isYou?: boolean;
	/** An account that no member has connected. */
	unlinked?: boolean;
}

const NOT_LINKED: StatusDef = {
	label: "Not connected",
	icon: UnlinkIcon,
	badgeVariant: "outline",
	description: "No member of this workspace has connected this account.",
};

const MOST_ACCOUNTS = 3;
const MOST_PLACES = 2;

export function personMark({ name, avatarUrl }: PersonIdentity, loading: boolean) {
	return loading ? (
		levelMarkSkeleton("round")
	) : (
		<PersonAvatar size="lg" person={{ name, avatarUrl }} />
	);
}

export function personState({ isYou = false, unlinked = false }: PersonIdentity) {
	if (!isYou && !unlinked) {
		return;
	}
	return (
		<>
			{isYou && <Badge variant="muted">You</Badge>}
			{unlinked && (
				<StatusTooltip
					openOnTap
					bare
					def={NOT_LINKED}
					render={<StatusBadge def={NOT_LINKED} render={<button type="button" />} />}
				/>
			)}
		</>
	);
}

/** The rest of a list as a number, with the names one hover away. */
function More({ names, noun }: { names: readonly string[]; noun?: string }) {
	if (names.length === 0) {
		return null;
	}
	return (
		<span title={names.join(", ")} className="shrink-0 tabular-nums">
			+{names.length}
			<span className="sr-only"> more{noun !== undefined && ` ${noun}`}</span>
		</span>
	);
}

export function personFacts({
	accounts,
	places = [],
	placesLabel = "Memberships",
	lastEvent,
}: PersonIdentity): LevelFactList {
	return [
		accounts.length > 0
			? {
					label: "Accounts",
					value: (
						<span className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
							{accounts.slice(0, MOST_ACCOUNTS).map(({ provider, name, host, href }) => (
								<ProviderLink key={`${provider}:${host ?? ""}:${name}`} href={href}>
									<AccountRef provider={provider} name={name} host={host} />
								</ProviderLink>
							))}
							<More
								names={accounts
									.slice(MOST_ACCOUNTS)
									.map(
										({ provider, name }) => `${byProvider.get(provider)?.name ?? provider} ${name}`,
									)}
								noun="accounts"
							/>
						</span>
					),
				}
			: undefined,
		places.length > 0
			? {
					label: placesLabel,
					icon: MapPinIcon,
					value: (
						<span className="flex min-w-0 flex-wrap items-center gap-x-1.5">
							{places.slice(0, MOST_PLACES).map(({ name, link }, index) => (
								<span key={name} className="min-w-0">
									<InlineLink tone="muted" render={link}>
										<bdi>{name}</bdi>
									</InlineLink>
									{index < Math.min(places.length, MOST_PLACES) - 1 && ","}
								</span>
							))}
							<More names={places.slice(MOST_PLACES).map(({ name }) => name)} />
						</span>
					),
				}
			: undefined,
		lastEvent === undefined
			? undefined
			: { label: "Last activity", icon: HistoryIcon, value: <RelativeTime value={lastEvent} /> },
	];
}
