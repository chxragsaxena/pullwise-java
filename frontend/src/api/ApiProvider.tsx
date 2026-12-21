import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createContext, useContext, useState, type ReactNode } from "react";
import type { ApiClient } from "./client";

const ApiContext = createContext<ApiClient | null>(null);

/** How long fetched data counts as fresh: pages shown again within this time reuse it without asking the server. */
const FRESH_FOR_MS = 15_000;

/** Supplies the API client and a cache for what it fetches, so both can be swapped (real, mock, test). */
export function ApiProvider({ client, children }: { client: ApiClient; children: ReactNode }) {
  // One cache per provider: a test, or a different client, never sees another's data.
  // No query retries here: the HTTP client already retries a sleeping server, and real errors should show at once.
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: FRESH_FOR_MS } } }),
  );
  return (
    <ApiContext.Provider value={client}>
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    </ApiContext.Provider>
  );
}

export function useApi(): ApiClient {
  const client = useContext(ApiContext);
  if (!client) throw new Error("useApi must be used inside <ApiProvider>");
  return client;
}
