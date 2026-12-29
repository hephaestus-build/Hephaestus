import { fn } from "storybook/test";
import { ProductFeedbackButton } from "@/areas/operations/product-feedback/ProductFeedbackButton";

export const feedbackButton = <ProductFeedbackButton onSendFeedback={fn()} />;
