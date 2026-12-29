import { InlineLink } from "@/components/ui/inline-link";
import { Link } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function DocumentLink({ title, href }: { title: string; href?: string }) {
	return (
		<span className={styles.documentLink}>
			<Link size={iconSize.metadata} />
			<InlineLink href={href} external tone="inherit">
				<bdi>{title}</bdi>
			</InlineLink>
		</span>
	);
}
