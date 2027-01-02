import type { RegisterAppWritable, UpdateAppWritable } from "@/api/types.gen";

export type AppChange =
	| { mode: "register"; body: RegisterAppWritable }
	| { mode: "update"; id: string; body: UpdateAppWritable }
	| { mode: "remove"; id: string };
