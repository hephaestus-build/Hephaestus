import type { UserInfo } from "@/api/types.gen";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { userActor } from "./actor";
import { GitLabAvatar } from "./Identity";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

/** An account as GitLab names it in a sentence. Nothing shows for an account that the reader cannot see. */
export function Person({ user }: { user: UserInfo }) {
	if (!isAvailableReference(user.reference)) {
		return null;
	}
	const { actor, url } = userActor({ ...user, reference: user.reference });
	return (
		<span className={css.pair}>
			<GitLabAvatar actor={actor} />
			<ProviderLink href={url}>
				<bdi className={css.strong}>{actor.name}</bdi>
			</ProviderLink>
		</span>
	);
}
