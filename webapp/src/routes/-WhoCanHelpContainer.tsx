import { useOperatorStatement } from "@/areas/accounts/privacy/hooks/use-operator-statement";
import { WhoCanHelp } from "@/areas/operations/productfeedback/help/WhoCanHelp";

/** Whom the reader asks: whoever the server's operator names. */
export function WhoCanHelpContainer() {
	const operator = useOperatorStatement().state;
	return (
		<WhoCanHelp
			contact={operator.status === "ready" ? operator.statement.supportResources : undefined}
			loading={operator.status === "loading"}
		/>
	);
}
