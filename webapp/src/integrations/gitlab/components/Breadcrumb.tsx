import { cn } from "cn";
import { Project } from "@/integrations/gitlab/foundations/glyphs";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function GitLabBreadcrumb({ path }: { path: readonly string[] }) {
	return (
		<ol className={cn(css.base, parts.crumbs)} aria-label="Breadcrumb">
			{path.map((text, i) => (
				<li key={i}>
					{i === 0 ? <Project /> : <span aria-hidden="true">/</span>}
					<bdi>{text}</bdi>
				</li>
			))}
		</ol>
	);
}
