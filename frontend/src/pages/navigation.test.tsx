import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { describe, expect, it, vi } from "vitest";
import { App } from "../App";
import { ApiProvider } from "../api/ApiProvider";
import type { ApiClient } from "../api/client";
import { createMockClient } from "../api/mockClient";

function renderApp(client: ApiClient) {
  return render(
    <ApiProvider client={client}>
      <MemoryRouter initialEntries={["/"]}>
        <App />
      </MemoryRouter>
    </ApiProvider>,
  );
}

const fast = () => createMockClient({ latencyMs: 0, stepDelayMs: 1 });

describe("the data cache across pages", () => {
  // Before the cache, this walk made 5 requests: the review list twice and the suggestions three times.
  it("asks the server once for data that pages share, not on every visit", async () => {
    const client = fast();
    const listReviews = vi.spyOn(client, "listReviews");
    const listRecentRepos = vi.spyOn(client, "listRecentRepos");
    renderApp(client);

    await screen.findByText("acme/orders-service"); // Home
    await userEvent.click(screen.getByRole("link", { name: "Ask" }));
    await screen.findByRole("heading", { name: "Ask about a repository" }); // Ask
    await userEvent.click(screen.getByRole("link", { name: /PullWise/ }));
    await screen.findByText("acme/orders-service"); // Home again

    expect(listReviews).toHaveBeenCalledTimes(1);
    expect(listRecentRepos).toHaveBeenCalledTimes(1);
  });

  it("shows a review you just started when you come back to the list", async () => {
    // A slow review, so it is still running when we return: only the invalidation can put it on the list.
    renderApp(createMockClient({ latencyMs: 0, stepDelayMs: 60_000 }));
    await screen.findByText("acme/orders-service"); // the list is cached now

    await userEvent.type(screen.getByLabelText("GitHub pull request link"), "https://github.com/zed/zebra/pull/7");
    await userEvent.click(screen.getByRole("button", { name: "Review PR" }));
    await screen.findByRole("heading", { name: "Reviewing your pull request" });
    await userEvent.click(screen.getByRole("link", { name: /PullWise/ }));

    // Without invalidating the cached list, this would still be the old list.
    expect(await screen.findByText("zed/zebra")).toBeInTheDocument();
  });

  it("drops what was cached for a signed-in user when they sign out", async () => {
    const client = fast();
    await client.login();
    const listRecentRepos = vi.spyOn(client, "listRecentRepos");
    renderApp(client);

    expect(await screen.findByText("Your repositories:")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Sign out" }));

    await waitFor(() => expect(screen.queryByText("Your repositories:")).not.toBeInTheDocument());
    expect(listRecentRepos).toHaveBeenCalledTimes(2); // asked again as the signed-out visitor, not served from cache
    expect(screen.getByRole("button", { name: /Sign in with GitHub/ })).toBeInTheDocument();
  });

  it("refreshes the review list when the user signs in", async () => {
    const client = fast();
    renderApp(client);
    expect(screen.queryByText("Your repositories:")).not.toBeInTheDocument();

    await userEvent.click(await screen.findByRole("button", { name: /Sign in with GitHub/ }));

    expect(await screen.findByText("Your repositories:")).toBeInTheDocument();
  });
});
