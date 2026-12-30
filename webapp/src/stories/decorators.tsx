import type { Decorator } from "@storybook/react-vite";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";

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
