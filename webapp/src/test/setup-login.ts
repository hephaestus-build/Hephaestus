import { installLoginProviders } from "@/domain/accounts/login";
import { loginDeclarations } from "@/domain/integrations/login";

installLoginProviders(loginDeclarations);
