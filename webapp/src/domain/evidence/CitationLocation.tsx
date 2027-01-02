import type { ProviderReference } from "@/api/types.gen";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

export function CitationLocation({
	reference,
	location,
}: {
	reference?: ProviderReference;
	location: string;
}) {
	const File = useWorkGlyph(
		"scm.file",
		isAvailableReference(reference) ? reference.origin.provider : undefined,
	);
	return (
		<span className="inline-flex max-w-full items-baseline gap-1 align-middle">
			<File aria-hidden className="size-3.5 shrink-0 self-center" />
			<code dir="ltr" className="min-w-0 break-all">
				{location}
			</code>
		</span>
	);
}
