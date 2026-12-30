import { Input } from "@/components/ui/input";
import { Switch } from "@/integrations/outline/components/Switch";
import { Globe, Copy, Settings, Info } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export type PublicLink =
	| { state: "private" }
	| { state: "published"; host: string; slug: string; excludeChildren?: boolean; error?: string }
	| { state: "inherited"; source: "collection" | "document"; title: string; url: string };
export function PublicAccess({
	access,
	onSlugChange,
}: {
	access: PublicLink;
	onSlugChange?: (slug: string) => void;
}) {
	return (
		<div className={styles.access}>
			<div className={styles.member}>
				<span className={styles.web}>
					<Globe size={iconSize.metadata} />
				</span>
				<div>
					<strong>Publish to web</strong>
					<p className={styles.muted}>
						{access.state === "inherited" ? (
							<>
								Anyone with the link can access because the{" "}
								{access.source === "collection" ? "containing collection" : "parent document"},{" "}
								<u>{access.title}</u>, is shared
							</>
						) : (
							"Allow anyone with the link to access"
						)}
					</p>
				</div>
				{access.state !== "inherited" && (
					<Switch label="Publish to internet" checked={access.state === "published"} />
				)}
			</div>
			{access.state !== "private" && (
				<div className={styles.url}>
					<div
						className={styles.input}
						data-invalid={access.state === "published" && access.error !== undefined}
					>
						{access.state === "inherited" ? (
							<bdi dir="ltr">{access.url}</bdi>
						) : (
							<>
								<bdi dir="ltr">{access.host}/s/</bdi>
								{onSlugChange ? (
									<Input
										aria-label="Public link"
										aria-invalid={access.error !== undefined}
										value={access.slug}
										onValueChange={onSlugChange}
									/>
								) : (
									<bdi dir="ltr">{access.slug}</bdi>
								)}
							</>
						)}
						<span role="img" aria-label="Copy public link">
							<Copy size={iconSize.metadata} />
						</span>
					</div>
					{access.state === "published" && (
						<span role="img" aria-label="Share settings">
							<Settings />
						</span>
					)}
				</div>
			)}
			{access.state === "published" && access.error !== undefined && (
				<p className={styles.error} role="alert">
					{access.error}
				</p>
			)}
			{access.state === "published" && access.excludeChildren === true && (
				<p className={styles.muted}>
					<Info size={iconSize.disclosure} /> Nested documents are not shared on the web.
				</p>
			)}
		</div>
	);
}
