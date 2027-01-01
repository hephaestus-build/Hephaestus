import { setupGlyph } from "@/domain/integrations/setup-glyph";
import { Mark as GitHubIcon } from "@/integrations/github/components/Mark";

const load = async () => import("./artwork");

export const RepositoryIcon = setupGlyph(GitHubIcon, load, "github.repository");
