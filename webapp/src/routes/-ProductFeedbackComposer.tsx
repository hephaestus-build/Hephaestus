import { Link, useNavigate } from "@tanstack/react-router";
import type { InputController } from "@ui-sdk/core/input";
import { type RefObject, useEffect, useRef } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	useProductFeedbackSharing,
	useSubmitProductFeedback,
} from "@/areas/operations/hooks/use-product-feedback";
import {
	PAGE_PATH_MAX_LENGTH,
	type ProductFeedbackComposerView,
	ProductFeedbackDialog,
} from "@/areas/operations/product-feedback/ProductFeedbackDialog";
import { receiptLine } from "@/areas/operations/product-feedback/sharing-copy";
import { InlineLink } from "@/components/ui/inline-link";
import { toast } from "@/lib/toast";

import { WhoCanHelpContainer } from "./-WhoCanHelpContainer";

interface ProductFeedbackComposerProps {
	view: ProductFeedbackComposerView;
	onViewChange: (view: ProductFeedbackComposerView) => void;
	/** The screen the report is about, without the ids or search of its address. */
	route: string;
	workspaceSlug?: string;
	/** The button of the account menu; Close returns focus there. */
	returnFocus: RefObject<HTMLElement | null>;
	messageController: InputController;
}

/** The composer loads on the first send action, then stays mounted to preserve a closed draft. */
export default function ProductFeedbackComposer({
	view,
	onViewChange,
	route,
	workspaceSlug,
	returnFocus,
	messageController,
}: ProductFeedbackComposerProps) {
	const navigate = useNavigate();
	// A refusal the person can read in the panel needs no toast; a minimized or closed panel does.
	const openRef = useRef(view === "open");
	useEffect(() => {
		openRef.current = view === "open";
	}, [view]);
	const { sharing } = useProductFeedbackSharing(view === "open");
	const feedback = useSubmitProductFeedback(workspaceSlug, {
		onAccepted: (receipt) => {
			onViewChange("closed");
			toast.success("Report sent", {
				description: receiptLine(receipt.route, sharing.status === "public"),
				duration: 10_000,
				action: {
					label: "View",
					onAction: () => {
						void navigate({ to: "/product-feedback", search: { chromeWorkspace: workspaceSlug } });
					},
				},
			});
		},
		onRejected: (message) => {
			if (!openRef.current) {
				toast.error("We could not confirm receipt", {
					description: message,
					action: { label: "Open draft", onAction: () => onViewChange("open") },
				});
			}
		},
	});
	return (
		<ProductFeedbackDialog
			view={view}
			onViewChange={(next) => {
				if (next !== "open" && !feedback.isPending) {
					feedback.reset();
				}
				onViewChange(next);
			}}
			pagePath={route.slice(0, PAGE_PATH_MAX_LENGTH)}
			returnFocus={returnFocus}
			messageController={messageController}
			sharing={sharing}
			pending={feedback.isPending}
			error={feedback.error}
			onSubmit={feedback.submit}
			whoCanHelp={<WhoCanHelpContainer onLeave={() => onViewChange("closed")} />}
			reportsLink={
				<InlineLink
					render={
						<Link
							to="/product-feedback"
							search={{ chromeWorkspace: workspaceSlug }}
							onClick={() => onViewChange("closed")}
						/>
					}
				>
					{PAGE_LABELS["feedback-history"]}
				</InlineLink>
			}
		/>
	);
}
