import { lazy, Suspense, type ComponentProps } from "react";
import type { Glyph, Artwork } from "./contract/define-integration";

// The setup pages need only their own tool. Keep its mark if the native icons cannot load.
export function setupGlyph(Mark: Glyph, load: () => Promise<{ adapter: Artwork }>, kind: string) {
	const Native = lazy(async () => {
		const loaded = await load().catch(() => undefined);
		return { default: loaded?.adapter.kind?.(kind) ?? Mark };
	});
	return function SetupGlyph(props: ComponentProps<Glyph>) {
		return (
			<Suspense fallback={<Mark {...props} />}>
				<Native {...props} />
			</Suspense>
		);
	};
}
