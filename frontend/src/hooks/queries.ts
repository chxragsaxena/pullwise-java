import { useQuery } from "@tanstack/react-query";
import { useApi } from "../api/ApiProvider";

/** Cache keys. Invalidating a key refetches whatever on screen uses it, so changes show up everywhere at once. */
export const queryKeys = {
  reviews: ["reviews"] as const,
  review: (id: string) => ["review", id] as const,
  finding: (reviewId: string, findingId: string) => ["finding", reviewId, findingId] as const,
  rules: ["rules"] as const,
  recentRepos: ["recent-repos"] as const,
  me: ["me"] as const,
};

export function useReviews() {
  const api = useApi();
  return useQuery({ queryKey: queryKeys.reviews, queryFn: () => api.listReviews() });
}

export function useReview(id: string) {
  const api = useApi();
  return useQuery({ queryKey: queryKeys.review(id), queryFn: () => api.getReview(id) });
}

export function useFinding(reviewId: string, findingId: string) {
  const api = useApi();
  return useQuery({ queryKey: queryKeys.finding(reviewId, findingId), queryFn: () => api.getFinding(reviewId, findingId) });
}

export function useRules() {
  const api = useApi();
  return useQuery({ queryKey: queryKeys.rules, queryFn: () => api.listRules() });
}

export function useCurrentUser() {
  const api = useApi();
  return useQuery({ queryKey: queryKeys.me, queryFn: () => api.getCurrentUser() });
}

const NONE: string[] = [];

/** The repositories the signed-in user used before, newest first. Suggestions are optional: any failure is empty. */
export function useRecentRepos(): string[] {
  const api = useApi();
  const recent = useQuery({ queryKey: queryKeys.recentRepos, queryFn: () => api.listRecentRepos() });
  return recent.data ?? NONE;
}
