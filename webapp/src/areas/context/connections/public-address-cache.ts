import {
	adminConfirmPublicAddressMutation,
	adminGetPublicAddressOptions,
	adminHoldProviderChangesMutation,
} from "@/api/@tanstack/react-query.gen";

export const publicAddressOptions = () => adminGetPublicAddressOptions();
export const addressChange = {
	confirm: adminConfirmPublicAddressMutation(),
	hold: adminHoldProviderChangesMutation(),
};
