import { useRouter } from "@tanstack/react-router";
import { PageNotice } from "@/components/patterns/page/StandardPageSurface";

import { useRestoreNotice } from "@/areas/accounts/hooks/use-restore-notice";
import { RestoreNoticeBanner } from "@/areas/accounts/restore-notice/RestoreNoticeBanner";

/**
 * The notice that follows a restore, above the page. The cache drop that goes with it runs on every
 * page, so an admin console also stops showing data from before the restore. The banner shows in the
 * app shell only: an admin who restored Hephaestus knows it, and the consoles carry their own state.
 */
export default function RestoreNoticeContainer({ showBanner }: { showBanner: boolean }) {
	const router = useRouter();
	// A page that renders its loader's data, such as the public activity page, holds it outside every query.
	const { banner, onDismiss } = useRestoreNotice(() => {
		void router.invalidate();
	});
	if (!showBanner || banner.status === "loading" || banner.status === "empty") {
		return null;
	}
	return (
		<PageNotice>
			<RestoreNoticeBanner state={banner} onDismiss={onDismiss} />
		</PageNotice>
	);
}
