import { llms } from "fumadocs-core/source";

import { DESCRIPTION, SITE_TITLE } from "@/lib/site";
import { source } from "@/lib/source";

// Server only: the Markdown twins, `llms.txt` and `llms-full.txt` are prerendered to static files.
export const docsLlms = llms(source, {
	renderPage: async (page) => {
		// The processed text keeps the `#` heading of an included file, which `dropIncludedTitle` drops from the page.
		const text = await page.data.getText("processed");
		return `# ${page.data.title ?? page.url}

${page.data.description ?? ""}

${text.replace(/^# .+\n+/u, "")}`;
	},
});

export const llmsHeader = `# ${SITE_TITLE}

> ${DESCRIPTION}
`;
