import { useMutation, useQueryClient } from "@tanstack/react-query";
import { updateStatusMutation } from "@/api/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useResumeWorkspace(workspaceSlug: string, workspaceName: string) {
	const queryClient = useQueryClient();
	const resume = useMutation({
		...updateStatusMutation(),
		onSuccess: async () => {
			toast.success(`${workspaceName} is active again`);
			// Every read of the workspace failed while it was suspended, the app chrome's included.
			await queryClient.invalidateQueries();
		},
	});
	return {
		resuming: resume.isPending,
		resumeError: resume.error == null ? undefined : problemDetailOf(resume.error),
		onResume: () => resume.mutate({ path: { workspaceSlug }, body: { status: "ACTIVE" } }),
	};
}
