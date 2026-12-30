import { Switch as SwitchControl } from "@/components/ui/switch";
import styles from "@/integrations/outline/foundations/Colors.module.css";

/** A snapshot has no control in the tab order. Only an interactive example supplies a change handler. */
export function Switch({
	checked,
	label,
	disabled = false,
	onChange,
}: {
	checked: boolean;
	label: string;
	disabled?: boolean;
	onChange?: (value: boolean) => void;
}) {
	const track = checked ? styles.checked : styles.unchecked;
	if (!onChange) {
		return <span role="img" aria-label={`${label}, ${checked ? "On" : "Off"}`} className={track} />;
	}
	return (
		<SwitchControl
			className={styles.switchTarget}
			aria-label={label}
			checked={checked}
			disabled={disabled}
			onCheckedChange={onChange}
		/>
	);
}
