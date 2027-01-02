import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	deleteProgramMutation,
	getProgramOptions,
	getProgramQueryKey,
	getProgramVersionOptions,
	listProgramsQueryKey,
	listProgramVersionsOptions,
	listProgramVersionsQueryKey,
	removeProgramContactMutation,
	saveProgramDraftMutation,
	setProgramAudienceMutation,
	setProgramContactMutation,
	setProgramStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import type { Program } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type { ProgramAudienceDialogProps } from "./ProgramAudienceDialog";
import type { ProgramContactDialogProps } from "./ProgramContactDialog";
import type { ProgramPageProps, ProgramWrite } from "./ProgramPage";
import type { ProgramVersionDialogProps } from "./ProgramVersionDialog";
import { type ProgramPath, useProgramPreview } from "./use-program-preview";

/** The server refuses a change of a program that changed since this page read it. */
const programHadChanged = (error: unknown) => problemStatusOf(error) === 409;

/** One program with everything that an admin can do to it. `onDeleted` leaves the page of a deleted program. */
export function useProgram(path: ProgramPath, onDeleted: () => Promise<void>) {
	const { workspaceSlug } = path;
	const queryClient = useQueryClient();
	/** The open dialog, with the revision that it shows, so a later change by somebody else is refused. */
	const [choosing, setChoosing] = useState<{ what: "people" | "contact"; revision: number } | null>(
		null,
	);
	const [version, setVersion] = useState<number | null>(null);

	const read = useQuery(getProgramOptions({ path }));
	// A failed read in the background keeps the program, and with it what the admin typed. A program that is gone goes.
	const program = problemStatusOf(read.error) === 404 ? undefined : read.data;
	const preview = useProgramPreview(path, program, read);
	const versions = useQuery(listProgramVersionsOptions({ path }));
	const versionRead = useQuery({
		...getProgramVersionOptions({ path: { ...path, number: version ?? 0 } }),
		enabled: version !== null,
	});

	const listKey = listProgramsQueryKey({ path: { workspaceSlug } });
	const programKey = getProgramQueryKey({ path });
	const write = {
		onSuccess: async (changed: Program) => {
			// A read that started before this answer would put the old program back.
			await queryClient.cancelQueries({ queryKey: programKey });
			queryClient.setQueryData(programKey, changed);
			void queryClient.invalidateQueries({ queryKey: listKey });
		},
		// The page shows the program as it is now before it says that the change was refused.
		onError: async (error: unknown) => {
			if (programHadChanged(error)) {
				await queryClient.invalidateQueries({ queryKey: programKey });
			}
		},
	};
	/** Reports a refused change that has no form to show it in. */
	const reportRefusal = async (title: string, error: unknown) => {
		await write.onError(error);
		if (programHadChanged(error)) {
			toast.warning(title, {
				description:
					"Somebody changed the program since you opened it. The page shows it as it is now. Check it, then try again.",
			});
		} else {
			toast.error(title, { description: problemDetailOf(error) });
		}
	};

	const save = useMutation({ ...saveProgramDraftMutation(), ...write });
	/** A write from a dialog, which stays open until the server took it. */
	const dialogWrite = (saved: string) => ({
		onSuccess: async (changed: Program) => {
			await write.onSuccess(changed);
			setChoosing(null);
			toast.success(saved);
		},
		onError: async (error: unknown) => {
			await write.onError(error);
			if (programHadChanged(error)) {
				const now = queryClient.getQueryData<Program>(programKey);
				setChoosing((open) => (open && now ? { ...open, revision: now.revision } : null));
			}
		},
	});
	const setAudience = useMutation({
		...setProgramAudienceMutation(),
		...dialogWrite("People saved"),
	});
	const setContact = useMutation({
		...setProgramContactMutation(),
		...dialogWrite("Person to ask saved"),
	});
	const removeContact = useMutation({
		...removeProgramContactMutation(),
		...dialogWrite("The program names nobody to ask now"),
	});
	const contactError = setContact.error ?? removeContact.error;
	const setStatus = useMutation({
		...setProgramStatusMutation(),
		onSuccess: async (changed, { body }) => {
			await write.onSuccess(changed);
			void queryClient.invalidateQueries({
				queryKey: listProgramVersionsQueryKey({ path }),
			});
			toast.success(body.status === "PUBLISHED" ? "Program published" : "Program withdrawn");
		},
		onError: async (error, { body }) =>
			reportRefusal(
				body.status === "PUBLISHED"
					? "We could not publish the program"
					: "We could not withdraw the program",
				error,
			),
	});
	const remove = useMutation({
		...deleteProgramMutation(),
		onSuccess: async () => {
			void queryClient.invalidateQueries({ queryKey: listKey });
			await onDeleted();
			queryClient.removeQueries({ queryKey: programKey });
			toast.success("Program deleted");
		},
		onError: async (error) => reportRefusal("We could not delete the program", error),
	});

	let pendingWrite: ProgramWrite | undefined;
	if (save.isPending) {
		pendingWrite = "save";
	} else if (setStatus.isPending) {
		pendingWrite = setStatus.variables.body.status === "PUBLISHED" ? "publish" : "withdraw";
	} else if (remove.isPending) {
		pendingWrite = "delete";
	}

	const page: ProgramPageProps["state"] =
		program === undefined
			? panelState(read, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					program,
					preview,
					versions: panelState(versions, (data) => ({
						status: "ready" as const,
						versions: data,
					})),
					pendingWrite,
					saveWasStale: programHadChanged(save.error),
					saveError: programHadChanged(save.error) ? undefined : save.error,
					onSave: (draft) => save.mutate({ path, body: { revision: program.revision, draft } }),
					onDiscard: () => save.reset(),
					onPublish: () =>
						setStatus.mutate({ path, body: { revision: program.revision, status: "PUBLISHED" } }),
					onWithdraw: () =>
						setStatus.mutate({ path, body: { revision: program.revision, status: "WITHDRAWN" } }),
					onDelete: async (revision) => remove.mutateAsync({ path, query: { revision } }),
					onChangeAudience: () => {
						setAudience.reset();
						setChoosing({ what: "people", revision: program.revision });
					},
					onChangeContact: () => {
						setContact.reset();
						removeContact.reset();
						setChoosing({ what: "contact", revision: program.revision });
					},
					onReadVersion: setVersion,
				};

	const closeDialog = () => setChoosing(null);
	return {
		page,
		/** A dialog names members, so the route reads them only now. */
		choosing: choosing?.what,
		audience: {
			program: choosing?.what === "people" && program !== undefined ? program : null,
			pending: setAudience.isPending,
			changedElsewhere: programHadChanged(setAudience.error),
			error: programHadChanged(setAudience.error) ? undefined : setAudience.error,
			onSave: (audience, accountIds) => {
				if (choosing !== null) {
					setAudience.mutate({
						path,
						body: { revision: choosing.revision, audience, accountIds },
					});
				}
			},
			onClose: closeDialog,
		} satisfies Omit<ProgramAudienceDialogProps, "members">,
		contact: {
			program: choosing?.what === "contact" && program !== undefined ? program : null,
			pending: setContact.isPending || removeContact.isPending,
			changedElsewhere: programHadChanged(contactError),
			error: programHadChanged(contactError) ? undefined : contactError,
			onSave: (accountId) => {
				if (choosing === null) {
					return;
				}
				const { revision } = choosing;
				// Only the last try counts, whichever of the two it was.
				setContact.reset();
				removeContact.reset();
				if (accountId === null) {
					removeContact.mutate({ path, query: { revision } });
				} else {
					setContact.mutate({ path, body: { revision, accountId } });
				}
			},
			onClose: closeDialog,
		} satisfies Omit<ProgramContactDialogProps, "members">,
		version: {
			version,
			state: panelState(versionRead, ({ program: published }) => ({
				status: "ready" as const,
				program: published,
			})),
			onClose: () => setVersion(null),
		} satisfies ProgramVersionDialogProps,
	};
}
