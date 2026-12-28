import { WhoCanHelp } from "@/areas/accounts/help/WhoCanHelp";
import { useOperatorStatement } from "@/areas/accounts/hooks/use-operator-statement";

/** Whom the reader asks: whoever the server's operator names. */
export function WhoCanHelpContainer({ onLeave }: { onLeave: () => void }) {
	const operator = useOperatorStatement().state;
	return (
		<WhoCanHelp
			contact={operator.status === "ready" ? operator.statement.supportResources : undefined}
			loading={operator.status === "loading"}
			onLeave={onLeave}
		/>
	);
}
