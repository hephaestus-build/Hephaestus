import { createFileRoute, notFound } from "@tanstack/react-router";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { validPracticeSlug } from "./-detail-address";
import { PracticeRead } from "./-PracticeDetail";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices_/$practiceSlug")({
	remountDeps: ({ params }) => params,
	loader: ({ params, context }) => {
		if (context.workspace?.practicesEnabled !== true || !validPracticeSlug(params.practiceSlug)) {
			throw notFound();
		}
	},
	head: pageHead("Practice"),
	component: PracticePage,
});

function PracticePage() {
	const { workspaceSlug, practiceSlug } = Route.useParams();
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Practice"
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/practices`,
							name: "Practices",
						}}
					/>
				}
			/>
			<PracticeRead workspaceSlug={workspaceSlug} practiceSlug={practiceSlug} />
		</PageLayout>
	);
}
