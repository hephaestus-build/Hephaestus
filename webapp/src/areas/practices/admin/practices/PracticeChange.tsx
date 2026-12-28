import { type ReactNode, useId } from "react";

/** Compare one field across versions. Put the decision directly below the values it affects. */
export function PracticeChange({
	label,
	versions,
	badge,
	children,
}: {
	label: string;
	versions: readonly { label: string; value: ReactNode }[];
	badge?: ReactNode;
	children?: ReactNode;
}) {
	const id = useId();
	return (
		<div
			role="group"
			aria-labelledby={id}
			className="@container/change min-w-0 space-y-3 py-4 text-start text-sm wrap-anywhere first:pt-0 last:pb-0"
		>
			<div className="flex flex-wrap items-center gap-2">
				<h3 id={id} className="font-semibold">
					{label}
				</h3>
				{badge}
			</div>
			<dl className="grid gap-3 @lg/change:grid-cols-2 @lg/change:has-[>:nth-child(3)]:grid-cols-3">
				{versions.map((version) => (
					<div key={version.label} className="min-w-0 space-y-1">
						<dt className="text-xs font-medium text-muted-foreground">{version.label}</dt>
						<dd>{version.value}</dd>
					</div>
				))}
			</dl>
			{children}
		</div>
	);
}
