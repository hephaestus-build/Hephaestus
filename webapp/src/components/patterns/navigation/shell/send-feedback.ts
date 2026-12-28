import { createContext } from "react";

/** Opens the feedback form of the shell, for a page that asks for a report. Absent for a visitor. */
export const SendFeedbackContext = createContext<(() => void) | undefined>(undefined);
