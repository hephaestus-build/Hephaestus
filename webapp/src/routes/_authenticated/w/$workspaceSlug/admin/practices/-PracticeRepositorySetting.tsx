import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { WorkspacePracticeRepositoryCard } from "@/areas/practices/admin/practices/WorkspacePracticeRepositoryCard";
import { usePracticeRepositorySetting } from "@/areas/practices/hooks/use-practice-repository-setting";

/** The practice repository card on Practice setup, with the Confirm access that its writes may ask for. */
export function PracticeRepositorySetting({ workspaceSlug }: { workspaceSlug: string }) {
	const { card, confirmation } = usePracticeRepositorySetting(workspaceSlug);
	return (
		<>
			<WorkspacePracticeRepositoryCard workspaceSlug={workspaceSlug} {...card} />
			<ConfirmAccessDialog {...confirmation} />
		</>
	);
}
