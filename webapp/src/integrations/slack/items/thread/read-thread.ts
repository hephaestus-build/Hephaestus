import { getSlackThread } from "@/api/sdk.gen";
import type { OwnItemRead } from "@/domain/integrations/contract/define-integration";
import { ownThread } from "./own-thread";

export const readThread: OwnItemRead = async (path, signal) => {
	const { data } = await getSlackThread({ path, signal, throwOnError: true });
	return ownThread(data);
};
