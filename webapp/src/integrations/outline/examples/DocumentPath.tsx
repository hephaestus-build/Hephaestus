import { More } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface Book {
	color: string | null;
	icon: string | null;
	name?: string;
	private?: boolean;
}

export function DocumentPath({
	path,
	collection,
}: {
	path: readonly string[];
	collection?: Pick<Book, "icon" | "color" | "name">;
}) {
	const collapsed = path.length > 3;
	return (
		<span className={styles.path}>
			{path.map((part, index) => {
				if (collapsed && index > 0 && index < path.length - 1) {
					return index === 1 ? (
						<bdi key={index} title={path.slice(1, -1).join(" / ")}>
							<span className="sr-only">{path.slice(1, -1).join(" / ")}</span>
							<More size={iconSize.action} />
						</bdi>
					) : null;
				}
				return (
					<bdi key={index}>
						{index === 0 && collection && <OutlineCollectionIcon {...collection} expanded />}
						{part}
					</bdi>
				);
			})}
		</span>
	);
}
