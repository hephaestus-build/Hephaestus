import { PersonAvatar } from "@/components/ui/avatar";
import { firstNonBlank, hasText } from "@/lib/text";

export interface AccountProfileProps {
	name?: string;
	username?: string;
	email?: string;
	avatarUrl?: string;
}

/** Whose account this is. The name and the picture come from the connected account. */
export function AccountProfile({ name, username, email, avatarUrl }: AccountProfileProps) {
	return (
		<div className="flex items-center gap-3">
			<PersonAvatar size="lg" person={{ avatarUrl, name, login: username }} />
			<div className="min-w-0 text-sm">
				<p className="font-medium wrap-anywhere">{firstNonBlank(name, username)}</p>
				{hasText(email) && <p className="wrap-anywhere text-muted-foreground">{email}</p>}
			</div>
		</div>
	);
}
