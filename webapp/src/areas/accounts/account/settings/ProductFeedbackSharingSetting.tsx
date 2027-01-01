import type { ProductFeedbackSharing, UpdateProductFeedbackSharing } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { hasText } from "@/lib/text";

import { SettingSkeleton, SettingSwitch } from "./SettingsGroup";

export type ProductFeedbackSharingSettingState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			sharing: ProductFeedbackSharing;
			/** The change in flight, which both switches wait out. */
			pending: boolean;
			onChange: (next: UpdateProductFeedbackSharing) => void;
	  };

export interface ProductFeedbackSharingSettingProps {
	state: ProductFeedbackSharingSettingState;
}

/** An instance with no public repository has nothing to choose. */
export function hasProductFeedbackSharing(state: ProductFeedbackSharingSettingState): boolean {
	return (
		state.status === "error" ||
		(state.status === "ready" && hasText(state.sharing.publicRepository))
	);
}

/**
 * The remembered choice about public GitHub issues, which a tick in the composer also sets, and the
 * opt-in mention. Each change is recorded with its date, so withdrawing is one switch.
 */
export function ProductFeedbackSharingSetting({ state }: ProductFeedbackSharingSettingProps) {
	if (state.status === "loading") {
		return <SettingSkeleton id="product-feedback" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load your choice about public issues" {...state} />;
	}
	const { sharing, pending, onChange } = state;
	const allowPublic = sharing.allowPublic === true;
	const repository = sharing.publicRepository ?? "the public repository";
	return (
		<>
			<SettingSwitch
				id="product-feedback"
				label={SETTINGS["product-feedback"].label}
				description={
					<>
						Feedback you send about Hephaestus can become a public issue in {repository}. You can
						still decide for each report.
					</>
				}
				checked={allowPublic}
				onChange={(next) => onChange({ allowPublic: next, mention: sharing.mention })}
				pending={pending}
				data-agent-hidden
				data-agent-confirm="Allows or stops public GitHub issues for your product feedback."
			/>
			{/* Until the first choice, a mention change would record "private" as that choice. */}
			{hasText(sharing.githubLogin) && sharing.allowPublic !== undefined && (
				<SettingSwitch
					label={`Mention @${sharing.githubLogin} on public issues`}
					description="Anyone can then see that you sent it."
					checked={sharing.mention}
					onChange={(next) => onChange({ allowPublic, mention: next })}
					pending={pending}
					data-agent-hidden
					data-agent-confirm="Adds or removes the mention of your GitHub account on public issues for your product feedback."
				/>
			)}
		</>
	);
}
