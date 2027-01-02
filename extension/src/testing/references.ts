import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";
import type { VisibleReference } from "~/api/types.gen";
import type { WorkPageProvider } from "~/shared/work-url";

export function site(provider: string, host: string, sourceKey = host): VisibleReference {
	return exampleWireReference({
		provider,
		host,
		sourceKey,
		kind: "tool",
		id: sourceKey,
		noun: { one: "tool", many: "tools" },
	});
}

export function codeReference({
	provider,
	host,
	path,
	id,
	kind,
	nativeLabel,
	title,
	url,
}: {
	provider: WorkPageProvider;
	host: string;
	path: string;
	id: string;
	kind: "github.pull_request" | "github.issue" | "gitlab.merge_request" | "gitlab.work_item";
	nativeLabel: string;
	title: string;
	url?: string;
}): VisibleReference {
	const place = exampleReference({
		provider,
		host,
		kind: provider === "GITLAB" ? "gitlab.project" : "github.repository",
		id: "repo-1",
		path,
	});
	return exampleWireReference({ provider, host, id, kind, nativeLabel, title, url, place });
}
