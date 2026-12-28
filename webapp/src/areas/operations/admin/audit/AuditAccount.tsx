import { InlineLink } from "@/components/ui/inline-link";

export function AuditAccount({
	label,
	email,
	accountId,
	filterBy,
	onFilter,
}: {
	label: string;
	email?: string;
	accountId?: number;
	filterBy: "actor" | "account";
	onFilter?: (id: number) => void;
}) {
	const filter = onFilter && accountId != null ? () => onFilter(accountId) : undefined;
	return (
		<InlineLink
			lines={1}
			title={email ?? (filter ? `Filter by ${label}` : undefined)}
			aria-description={filter ? `Filter by ${filterBy}` : undefined}
			onClick={filter}
		>
			{label}
		</InlineLink>
	);
}
