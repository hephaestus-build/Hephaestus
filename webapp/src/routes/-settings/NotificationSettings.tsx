import { useEmailPreferences } from "@/areas/accounts/account/hooks/use-email-preferences";
import { EmailPreferencesSection } from "@/areas/accounts/account/settings/EmailPreferencesSection";

export function NotificationSettings() {
	const preferences = useEmailPreferences();
	return <EmailPreferencesSection {...preferences} />;
}
