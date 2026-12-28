import { fn } from "storybook/test";

import { AboutPage } from "@/areas/site/about/AboutPage";
import type { AboutPeopleProps } from "@/areas/site/about/AboutPeople";
import { TEAM } from "@/areas/site/about/team";
import { AccessibilityPage } from "@/areas/site/AccessibilityPage";
import { ImprintPage } from "@/areas/site/ImprintPage";
import type { LegalContentState } from "@/areas/site/lib/legal";
import type { SiteReader } from "@/areas/site/OperatorText";
import { PrivacyPage } from "@/areas/site/PrivacyPage";
import { STORY_CONTRIBUTORS } from "@/stories/people-story-data";
import { ORBIT, ShellExample } from "@/stories/shell-pages";

import { NOT_PUBLISHED, PUBLISHED_IMPRINT, PUBLISHED_PRIVACY } from "./legal-texts";

export interface ShellWithPagesProps {
	reader: SiteReader;
	privacy?: LegalContentState;
	imprint?: LegalContentState;
	accessibility?: LegalContentState;
	/** What runs here. */
	environment?: keyof typeof RUNNING;
	contributors?: Omit<AboutPeopleProps, "team">;
}

/** The shell with the pages about the server at their real addresses, so the links of the menu work. */
export function ShellWithPages({
	reader,
	privacy = PUBLISHED_PRIVACY,
	imprint = PUBLISHED_IMPRINT,
	accessibility = NOT_PUBLISHED,
	environment = "Production",
	contributors = CONTRIBUTORS,
}: ShellWithPagesProps) {
	const running = RUNNING[environment];
	return (
		<ShellExample
			reader={reader === "signed-out" ? "signed-out" : "admin"}
			isAppAdmin={reader === "instance-admin"}
			workspaces={[ORBIT]}
			running={environment === "Production" ? { build: running.build } : running}
			pages={{
				"/privacy": <PrivacyPage reader={reader} state={privacy} />,
				"/imprint": <ImprintPage reader={reader} state={imprint} />,
				"/accessibility": (
					<AccessibilityPage
						reader={reader}
						state={accessibility}
						onReport={reader === "signed-out" ? undefined : fn()}
					/>
				),
				"/about": (
					<AboutPage
						reader={reader}
						build={running.build}
						people={{ team: TEAM, ...contributors }}
					/>
				),
			}}
		/>
	);
}

const CONTRIBUTORS: Omit<AboutPeopleProps, "team"> = {
	contributors: STORY_CONTRIBUTORS,
	contributorsState: { status: "ready" },
};

const COMMIT = "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0";

const RUNNING = {
	Production: { environmentName: "Production", build: { version: "0.74.0", commit: COMMIT } },
	Staging: { environmentName: "Staging", build: { version: "0.75.0-rc.2", commit: COMMIT } },
	Development: { environmentName: "Development", build: { version: "Development build" } },
};
