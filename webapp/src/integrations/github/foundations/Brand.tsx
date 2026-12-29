import { LockupGithubIcon, LogoGithubIcon } from "@primer/octicons-react";
import { cn } from "cn";
import { Link } from "@/integrations/github/components/Link";
import { Mark } from "@/integrations/github/components/Mark";
import { metrics } from "./metrics";
import { sources } from "./sources";
import b from "./Brand.module.css";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

export function Brand() {
	return (
		<div className={cn(s.base, g.guide)}>
			<p>Use the GitHub logo to identify the integration and an Octicon to identify the work.</p>
			<section className={s.stack}>
				<h2>Mark and wordmark</h2>
				<p>
					Use the Invertocat on its own when the reader already knows the provider. Use the lockup
					to introduce GitHub. Keep the mark and wordmark in their original positions.
				</p>
				<div className={g.pair}>
					{[
						["Black on light", s.lightSample],
						["White on dark", s.darkSample],
					].map(([label, theme]) => (
						<div key={label} className={cn(s.base, theme, g.card, s.stack)}>
							<h3>{label}</h3>
							<div className={s.group}>
								<Mark size={metrics.large} aria-hidden={false} />
								<LogoGithubIcon
									className={s.mark}
									size={metrics.large}
									aria-label="GitHub wordmark"
								/>
							</div>
							<LockupGithubIcon
								className={s.mark}
								size={metrics.large}
								aria-label="GitHub lockup"
							/>
						</div>
					))}
				</div>
			</section>
			<section className={s.stack}>
				<h2>Clear space</h2>
				<p>
					Leave a quarter of the mark’s width clear on each side. The dashed line shows the edge of
					that space. Keep the shape round and the background plain.
				</p>
				<div className={g.group}>
					{[metrics.icon, metrics.inline, metrics.portrait].map((size) => (
						<div key={size} className={cn(g.card, s.group)}>
							<div className={b.clearance} style={{ "--space": `${size / 4}px` }}>
								<Mark aria-hidden size={size} />
							</div>
							<div>
								<b>{size} px</b>
								<div>{size / 4} px clear</div>
							</div>
						</div>
					))}
				</div>
			</section>
			<p>
				Write GitHub as one word. Make the Hephaestus name more prominent when you show both brands.
				GitHub owns the GitHub and Invertocat trademarks.
			</p>
			<div className={s.group}>
				<Link text="GitHub brand" href={sources.brand} />
				<Link
					text="Clear space guide"
					href="https://brand.github.com/_next/static/media/logo-02.94014ca5.png"
				/>
			</div>
		</div>
	);
}
