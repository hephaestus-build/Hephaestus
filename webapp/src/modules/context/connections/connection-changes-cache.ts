import {
	createConnectionMutation,
	pauseConnectionMutation,
	resumeConnectionMutation,
	disconnectConnectionMutation,
	replaceConnectionTokenMutation,
} from "@/api/@tanstack/react-query.gen";
import { createConnection } from "@/api/sdk.gen";

export const pauseConnection = pauseConnectionMutation();
export const resumeConnection = resumeConnectionMutation();
export const startConnection = createConnectionMutation();
export const endConnection = disconnectConnectionMutation();

/** The admin entered a secret. Do not retain it after the form goes away. */
export const connectWithCredential = { ...startConnection, gcTime: 0 };
export const replaceCredential = { ...replaceConnectionTokenMutation(), gcTime: 0 };
export const connectWithStatus = {
	// The status says whether the server made a connection or changed the key of one that it has.
	mutationFn: async (options: Parameters<typeof createConnection>[0]) => {
		const { data, response } = await createConnection({ ...options, throwOnError: true });
		return { connection: data.connection, created: response.status === 201 };
	},
	gcTime: 0,
};
