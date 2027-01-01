import { Mark as GitHubIcon } from "@/integrations/github/components/Mark";
import { setupGlyph } from "@/integrations/setup-glyph";

const load = async () => import("./artwork");

export const RepositoryIcon = setupGlyph(GitHubIcon, load, "github.repository");
