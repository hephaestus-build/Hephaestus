import { EmailPreferencesSection } from "./EmailPreferencesSection";
import { useEmailPreferences } from "./use-email-preferences";

export function EmailPreferencesContainer() {
	const preferences = useEmailPreferences();
	return <EmailPreferencesSection {...preferences} />;
}
