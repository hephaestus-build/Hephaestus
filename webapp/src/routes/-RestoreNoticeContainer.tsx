import { RestoreNoticeBanner } from "@/components/layout/RestoreNoticeBanner";
import { useRestoreNotice } from "@/hooks/use-restore-notice";

/**
 * The notice that follows a restore, above the page. The cache drop that goes with it runs on every
 * page, so an admin console also stops showing data from before the restore. The banner shows in the
 * app shell only: an admin who restored Hephaestus knows it, and the consoles carry their own state.
 */
export default function RestoreNoticeContainer({ showBanner }: { showBanner: boolean }) {
	const { banner, onDismiss } = useRestoreNotice();
	if (!showBanner || banner.status === "loading" || banner.status === "empty") {
		return null;
	}
	return (
		<div className="px-4 pt-3">
			<RestoreNoticeBanner state={banner} onDismiss={onDismiss} />
		</div>
	);
}
