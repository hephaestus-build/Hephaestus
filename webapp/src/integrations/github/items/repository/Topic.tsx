import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function GitHubTopic({ name }: { name: string }) {
	return (
		<span className={cn(s.base, p.topic)}>
			<bdi>{name}</bdi>
		</span>
	);
}
