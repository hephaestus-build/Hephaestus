import { definePlugin } from "@oxlint/plugins";

import { confirmKeepsFocus } from "./rules/confirm-keeps-focus.ts";
import { conversationCatalogCopy } from "./rules/conversation-catalog-copy.ts";
import { destructiveIsAButton } from "./rules/destructive-is-a-button.ts";
import { moduleImports } from "./rules/module-imports.ts";
import { newTabLinkSaysSo } from "./rules/new-tab-link-says-so.ts";
import { noBusyAnnouncement } from "./rules/no-busy-announcement.ts";
import { noContextProvider } from "./rules/no-context-provider.ts";
import { noDirectQuoteRead } from "./rules/no-direct-quote-read.ts";
import { noFetchMock } from "./rules/no-fetch-mock.ts";
import { noFlatQueryProps } from "./rules/no-flat-query-props.ts";
import { noIchnaeaStatistics } from "./rules/no-ichnaea-statistics.ts";
import { noInlineWorkspaceRole } from "./rules/no-inline-workspace-role.ts";
import { noManualQueryKey } from "./rules/no-manual-query-key.ts";
import { noNetworkidle } from "./rules/no-networkidle.ts";
import { noNonAsciiFilename } from "./rules/no-non-ascii-filename.ts";
import { noNondeterministicRender } from "./rules/no-nondeterministic-render.ts";
import { noRawDocsUrl } from "./rules/no-raw-docs-url.ts";
import { noRedundantInTheDocument } from "./rules/no-redundant-in-the-document.ts";
import { noSpinnerInButton } from "./rules/no-spinner-in-button.ts";
import { noStoryA11yOverride } from "./rules/no-story-a11y-override.ts";
import { noUnsafeDefinitionLookup } from "./rules/no-unsafe-definition-lookup.ts";
import { noWithinCanvasElement } from "./rules/no-within-canvas-element.ts";
import { oneSoftFill } from "./rules/one-soft-fill.ts";
import { ownedInteraction } from "./rules/owned-interaction.ts";
import { playMustAssert } from "./rules/play-must-assert.ts";
import { preferAutoStoryTitle } from "./rules/prefer-auto-story-title.ts";
import { providerVocabulary } from "./rules/provider-vocabulary.ts";
import { samePageSearchKeepsScroll } from "./rules/same-page-search-keeps-scroll.ts";
import { svgNeedsAccessibleName } from "./rules/svg-needs-accessible-name.ts";

import { uiTextVoice } from "./rules/ui-text-voice.ts";

export default definePlugin({
	meta: { name: "hephaestus" },
	rules: {
		"module-imports": moduleImports,
		"conversation-catalog-copy": conversationCatalogCopy,
		"destructive-is-a-button": destructiveIsAButton,
		"ui-text-voice": uiTextVoice,
		"new-tab-link-says-so": newTabLinkSaysSo,
		"no-context-provider": noContextProvider,
		"no-direct-quote-read": noDirectQuoteRead,
		"no-fetch-mock": noFetchMock,
		"no-flat-query-props": noFlatQueryProps,
		"no-ichnaea-statistics": noIchnaeaStatistics,
		"no-inline-workspace-role": noInlineWorkspaceRole,
		"no-manual-query-key": noManualQueryKey,
		"no-networkidle": noNetworkidle,
		"no-unsafe-definition-lookup": noUnsafeDefinitionLookup,
		"no-non-ascii-filename": noNonAsciiFilename,
		"no-nondeterministic-render": noNondeterministicRender,
		"no-raw-docs-url": noRawDocsUrl,
		"no-redundant-in-the-document": noRedundantInTheDocument,
		"no-busy-announcement": noBusyAnnouncement,
		"no-spinner-in-button": noSpinnerInButton,
		"confirm-keeps-focus": confirmKeepsFocus,
		"no-story-a11y-override": noStoryA11yOverride,
		"no-within-canvas-element": noWithinCanvasElement,
		"one-soft-fill": oneSoftFill,
		"owned-interaction": ownedInteraction,
		"play-must-assert": playMustAssert,
		"prefer-auto-story-title": preferAutoStoryTitle,
		"provider-vocabulary": providerVocabulary,
		"same-page-search-keeps-scroll": samePageSearchKeepsScroll,
		"svg-needs-accessible-name": svgNeedsAccessibleName,
	},
});
