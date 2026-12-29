import { cn } from "cn";
import m from "./Mention.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Use a login or organization/team slug supplied by the source. */
export function Mention({ login, viewer = false }: { login: string; viewer?: boolean }) {
	return (
		<bdi dir="ltr" className={cn(s.at, viewer && m.viewer)}>
			@{login}
		</bdi>
	);
}
