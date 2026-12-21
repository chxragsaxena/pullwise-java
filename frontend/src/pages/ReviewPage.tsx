import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { Link, useParams } from "react-router-dom";
import { ApiError } from "../api/client";
import { EmptyState, ErrorState, LoadingState } from "../components/PageState";
import { PrSummary } from "../components/PrSummary";
import { ProgressView } from "../components/ProgressView";
import { ReviewWorkspace } from "../components/ReviewWorkspace";
import { queryKeys, useReview } from "../hooks/queries";
import { useReviewProgress } from "../hooks/useReviewProgress";
import { isTerminal } from "../lib/status";

export function ReviewPage() {
  const { id = "" } = useParams();
  const queryClient = useQueryClient();
  const review = useReview(id);
  const fetchedStatus = review.data?.status;
  const inProgress = fetchedStatus !== undefined && !isTerminal(fetchedStatus);

  const progress = useReviewProgress(id, inProgress);
  const streamedStatus = progress.latest?.status;
  const reload = () => void review.refetch();

  // When the stream reports the end, fetch the finished review (with findings), and refresh the list's counts.
  useEffect(() => {
    if (streamedStatus && isTerminal(streamedStatus)) {
      void queryClient.invalidateQueries({ queryKey: queryKeys.review(id) });
      void queryClient.invalidateQueries({ queryKey: queryKeys.reviews });
    }
  }, [streamedStatus, queryClient, id]);

  if (review.error) {
    if (review.error instanceof ApiError && review.error.code === "review_not_found") {
      return (
        <EmptyState title="Review not found">
          It may have been removed. <Link to="/">Start a new review</Link>.
        </EmptyState>
      );
    }
    return <ErrorState error={review.error} onRetry={reload} />;
  }
  if (!review.data) return <LoadingState label="Loading review" />;

  const data = review.data;

  if (data.status === "failed") {
    return (
      <>
        <PrSummary pullRequest={data.pullRequest} />
        <div className="page-state page-state--error" role="alert">
          <strong>The review could not be completed</strong>
          <span>{data.error?.message ?? "An unknown error occurred."}</span>
          <Link to="/" className="button button--secondary">
            Try another pull request
          </Link>
        </div>
      </>
    );
  }

  if (data.status === "completed") return <ReviewWorkspace review={data} />;

  return (
    <>
      <PrSummary pullRequest={data.pullRequest} />
      <ProgressView status={streamedStatus ?? data.status} events={progress.events} streamError={progress.error} />
    </>
  );
}
