import { InstanceEmailCard } from "./InstanceEmailCard";
import { useInstanceEmail } from "./use-instance-email";

export function InstanceEmailContainer() {
	const email = useInstanceEmail();
	return <InstanceEmailCard {...email} />;
}
