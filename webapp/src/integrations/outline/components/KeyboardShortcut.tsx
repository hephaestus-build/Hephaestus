import styles from "@/integrations/outline/foundations/Colors.module.css";

const keyNames = {
	"⌃": "Control",
	"⌘": "Command",
	"⇧": "Shift",
	"⌥": "Option",
	"↵": "Return",
	"↑": "Up",
	"↓": "Down",
	"→": "Right",
	"←": "Left",
	"⌫": "Backspace",
};
const spoken = new Map(Object.entries(keyNames));
export function KeyboardShortcut({ keys }: { keys: string }) {
	const names = keys
		.split(" ")
		.map((key) => spoken.get(key) ?? key)
		.join(" + ");
	return (
		<span className={styles.shortcut} role="img" aria-label={names}>
			{keys.split(" ").map((symbol, index) => (
				<span key={index}>
					{index > 0 && " + "}
					<kbd>{symbol}</kbd>
				</span>
			))}
		</span>
	);
}
