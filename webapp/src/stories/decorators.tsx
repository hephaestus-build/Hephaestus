import type { Decorator } from "@storybook/react-vite";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import type { ProviderType } from "@/lib/provider/provider-terms";
import { WorkProviderContext } from "@/lib/work-provider-context";
import { useProviderColors } from "@/runtime/theme/provider-colors";

/**
 * Paints a story in a provider's colours from the document root, as the app does, so that the
 * `--color-provider-*` tokens reach the story's drawers and tooltips too, and so that a sentence
 * names the work the way the provider does ("merge requests" on GitLab).
 */
export function withProvider(provider: ProviderType): Decorator {
	return function ProviderDecorator(Story) {
		useProviderColors(provider);
		return (
			<WorkProviderContext value={provider}>
				<Story />
			</WorkProviderContext>
		);
	};
}

export const withStandardPage: Decorator = (Story) => (
	<StandardPageSurface>
		<Story />
	</StandardPageSurface>
);

export const withWidePage: Decorator = (Story) => (
	<PageLayout>
		<Story />
	</PageLayout>
);

/**
 * A plausible admin page behind an overlay story, so a drawer's scrim, its peek and its dismiss can
 * be judged against something rather than against an empty canvas. Deliberately generic: the point
 * is the surface behind, not any particular screen.
 */
export const withPageBehind: Decorator = (Story) => (
	<>
		<StandardPageSurface>
			<PageLayout>
				<PageHeader
					title="Practice setup"
					description="Organize this workspace’s practices and add suggestions from the instance catalog."
				/>
				<div className="space-y-2">
					{["Review-ready work", "Documentation", "Collaboration"].map((group) => (
						<div key={group} className="rounded-lg border p-4">
							<p className="font-medium">{group}</p>
							<p className="text-sm text-muted-foreground">3 practices</p>
						</div>
					))}
				</div>
			</PageLayout>
		</StandardPageSurface>
		<Story />
	</>
);
