import { Button } from "@/components/ui/button";
import { formatTime } from "@/lib/dates";

export interface EmergencyAccessBarProps {
	organizationName: string;
	workspaceName: string;
	expiresAt: Date;
	pending: boolean;
	error?: string;
	onEnd: () => void;
}

export function EmergencyAccessBar({
	organizationName,
	workspaceName,
	expiresAt,
	pending,
	error,
	onEnd,
}: EmergencyAccessBarProps) {
	return (
		<section
			aria-label="Emergency access"
			className="flex flex-wrap items-center justify-between gap-3 border-b bg-muted px-4 py-2 text-sm"
		>
			<div className="min-w-0">
				<p className="font-medium wrap-anywhere">
					{organizationName} · {workspaceName}
				</p>
				<p>
					Emergency access until{" "}
					<time dateTime={expiresAt.toISOString()}>{formatTime(expiresAt)}</time>
				</p>
				{error !== undefined && error.length > 0 && (
					<p role="alert" className="text-destructive">
						{error}
					</p>
				)}
			</div>
			<Button size="sm" variant="outline" pending={pending} onClick={onEnd}>
				End emergency access
			</Button>
		</section>
	);
}
