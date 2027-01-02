import { useMutation, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useState } from "react";

import { listLearningReleasesOptions } from "@/api/@tanstack/react-query.gen";
import { keepOwnLearningText, takeLearningRelease } from "@/api/sdk.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { panelState } from "@/lib/panel-state";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { always, type Release } from "./learning-api";
import { LearningReleasesPage } from "./LearningReleasesPage";
import { useLearningRefresh } from "./use-managed-entries";

interface Decision {
	release: Release;
	decision: "TAKE" | "KEEP";
}

/** Learning > Manage > New texts of the catalog. */
export function LearningReleasesContainer({
	workspaceSlug,
	openKey,
}: {
	workspaceSlug: string;
	openKey: string | undefined;
}) {
	const { refresh } = useLearningRefresh(workspaceSlug);
	const releases = useQuery(listLearningReleasesOptions({ path: { workspaceSlug } }));
	const [changedKey, setChangedKey] = useState<string | null>(null);

	const decide = useMutation({
		mutationFn: async ({ release, decision }: Decision) => {
			const { key, currentVersion, offeredTag } = release;
			const send = decision === "TAKE" ? takeLearningRelease : keepOwnLearningText;
			return send({
				path: { workspaceSlug, key },
				body: { currentVersion, offeredTag },
				throwOnError: true,
			});
		},
		onSuccess: async (_, { release, decision }) => {
			await refresh();
			setChangedKey(null);
			if (decision === "TAKE") {
				toast.success(`Members see the new text of “${release.offered.name}”`, {
					description: "The text before it stays in the versions.",
				});
			} else {
				toast.success(`“${release.current.name}” keeps your text`, {
					description: "The new text of the catalog is in the versions.",
				});
			}
		},
		onError: async (error, { release }) => {
			await refresh();
			if (isProblemType(error, "changed-since-shown")) {
				setChangedKey(release.key);
			} else {
				toast.error("We could not save your decision", { description: problemDetailOf(error) });
			}
		},
	});

	return (
		<LearningReleasesPage
			back={
				<PageBack
					parent={{
						path: `/w/${encodeURIComponent(workspaceSlug)}/admin/learning`,
						name: "Learning",
					}}
				/>
			}
			state={panelState(releases, (data) => ({
				status: "ready" as const,
				releases: always(data),
			}))}
			openKey={openKey}
			pending={
				decide.isPending
					? { key: decide.variables.release.key, decision: decide.variables.decision }
					: null
			}
			changedKey={changedKey}
			entryLink={({ key }) => (
				<Link to="/w/$workspaceSlug/admin/learning/entries/$key" params={{ workspaceSlug, key }} />
			)}
			onTake={(release) => decide.mutate({ release, decision: "TAKE" })}
			onKeep={(release) => decide.mutate({ release, decision: "KEEP" })}
		/>
	);
}
