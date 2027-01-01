import { Surface, type SurfaceProps } from "@/integrations/outline/components/Surface";
import { adapter } from "@/integrations/outline/integration";
import { iconSize } from "./tokens";
import styles from "./Colors.module.css";

export function Brand({ register }: SurfaceProps) {
	return (
		<Surface register={register}>
			<span className={styles.brand}>
				<adapter.mark size={register === "native" ? iconSize.brand : iconSize.action} aria-hidden />
				{register === "native" ? adapter.name.toLowerCase() : adapter.name}
			</span>
		</Surface>
	);
}
