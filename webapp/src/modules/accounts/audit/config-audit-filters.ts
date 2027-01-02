import { dayAfterInstant, dayStartInstant, toDateRange } from "@/lib/date-range-search";
import { narrowToEnum } from "@/lib/search-params";
import type { ConfigAuditSearch } from "@/modules/accounts/audit/audit-search";
import { ACTION_LABELS, ENTITY_TYPE_LABELS } from "@/modules/accounts/audit/config-audit-format";
import { valuesOf } from "@/modules/accounts/audit/label-values";

const ENTITY_TYPES = valuesOf(ENTITY_TYPE_LABELS);
const ACTIONS = valuesOf(ACTION_LABELS);

/** The server's filters for the settings changes that `search` asks for. */
export function configAuditFilters(search: ConfigAuditSearch) {
	const dateRange = toDateRange(search);
	return {
		entityType: narrowToEnum(search.entityType, ENTITY_TYPES),
		action: narrowToEnum(search.action, ACTIONS),
		actorId: search.actorId,
		from: dateRange?.from ? dayStartInstant(dateRange.from) : undefined,
		to: dateRange?.to ? dayAfterInstant(dateRange.to) : undefined,
	};
}

/** One page of the settings changes that `search` asks for. */
export function configAuditQuery(search: ConfigAuditSearch, size: number) {
	return { size, ...configAuditFilters(search) };
}
