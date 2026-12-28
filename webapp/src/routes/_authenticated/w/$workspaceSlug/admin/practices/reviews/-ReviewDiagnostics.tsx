import { lazy, Suspense, useState } from "react";

import { Section } from "@/components/patterns/page/Section";
import { Skeleton } from "@/components/ui/skeleton";

const DiagnosticReads = lazy(async () => {
	const diagnostics = await import("./-ReviewDiagnosticReads");
	return { default: diagnostics.DiagnosticReads };
});

export function ReviewDiagnostics({ delivery = false }: { delivery?: boolean }) {
	const [open, setOpen] = useState(!delivery);
	return (
		<Section
			title={delivery ? "Delivery breakdown" : "Review activity"}
			fold={{ open, onOpenChange: setOpen }}
		>
			{open && (
				<Suspense fallback={<Skeleton className="h-48 w-full" aria-hidden />}>
					<DiagnosticReads delivery={delivery} />
				</Suspense>
			)}
		</Section>
	);
}
