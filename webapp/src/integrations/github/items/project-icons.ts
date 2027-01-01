import { setupGlyph } from "@/domain/integrations/setup-glyph";
import { Mark } from "@/integrations/github/components/Mark";

const load = async () => import("@/integrations/github/artwork");
const icon = (kind: string) => setupGlyph(Mark, load, kind);

/** The icons of GitHub for a page about a project there, without the icons of any other tool. */
export const MessagesSquareIcon = icon("scm.discussion");
export const LightbulbIcon = icon("scm.idea");
export const GitPullRequestIcon = icon("github.pull_request");
export const BugIcon = icon("scm.bug");
export const TagIcon = icon("scm.release");
export const GitCommitHorizontalIcon = icon("scm.commit");
export const GitBranchIcon = icon("scm.branch");
