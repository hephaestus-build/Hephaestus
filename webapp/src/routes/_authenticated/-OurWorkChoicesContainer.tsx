import { FirstAgreementCard } from "@/components/conversation/FirstAgreementCard";
import { useFirstAgreement } from "@/hooks/use-first-agreement";

export interface OurWorkChoicesContainerProps {
	/** After the person saves or declines, such as to close the choices. */
	onAnswered: () => void;
}

/**
 * The first agreement card on Our work, with its reads and its one save. Our work loads this module
 * only after Show choices, so the card stays out of the page's first load.
 */
export default function OurWorkChoicesContainer({ onAnswered }: OurWorkChoicesContainerProps) {
	const firstAgreement = useFirstAgreement({ enabled: true, place: "our-work", onAnswered });
	return (
		<FirstAgreementCard
			state={firstAgreement.state}
			onSave={firstAgreement.onSave}
			onDecline={firstAgreement.onDecline}
		/>
	);
}
