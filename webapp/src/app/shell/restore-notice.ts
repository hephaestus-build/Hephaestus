import { lazy } from "react";

export const loadRestoreNotice = async () =>
	import("@/modules/accounts/account/RestoreNoticeContainer");

/** The restore notice loads after the page, only for someone who signed in. */
export const RestoreNoticeContainer = lazy(loadRestoreNotice);
