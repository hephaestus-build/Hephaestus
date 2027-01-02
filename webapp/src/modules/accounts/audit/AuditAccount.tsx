import { Button } from "@/components/ui/button";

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
	if (!onFilter || accountId == null) {
		return (
			<span className="truncate" title={email}>
				{label}
			</span>
		);
	}

	// The button is a flex container. Only its text child can draw the ellipsis.
	return (
		<Button
			variant="link"
			size="inline"
			title={email ?? `Filter by ${label}`}
			aria-description={`Filter by ${filterBy}`}
			onClick={() => onFilter(accountId)}
			className="min-w-0 shrink justify-start"
		>
			<span className="truncate">{label}</span>
		</Button>
	);
}
