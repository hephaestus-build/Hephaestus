import { DocLink } from "@/components/common/DocLink";

/**
 * The first two guarantees in short form, with a link to the privacy page for access and exports
 * (`docs/contributor/practice-feedback-language.mdx` § Guarantees). The first-contact pages (the
 * landing and About heroes, and the sign-in card) show it, so the words have one home.
 */
export function FeedbackTrustNote({ className }: { className?: string }) {
	return (
		<p className={className}>
			Feedback is about your work, without scores, grades or ranks. AI writes it and can make
			mistakes, so check it against your work.{" "}
			<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
		</p>
	);
}
