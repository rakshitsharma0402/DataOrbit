import { useCallback, useState } from 'react';

import { listEvents, listJobs } from '../api/client.ts';
import type { EventResponse, JobResponse } from '../types/api.ts';
import { formatInstant } from './format.ts';
import { Pager } from './Pager.tsx';
import { usePagedList } from './usePagedList.ts';

export const HISTORY_PAGE_SIZE = 10;

interface DatasetHistoryProps {
  readonly datasetId: string;
  /** Changes whenever the history may have grown, for example when the job state changes. */
  readonly version: string;
}

/** Job attempts and processing events, each fetched and paged separately (handbook chapter 16). */
export function DatasetHistory({ datasetId, version }: DatasetHistoryProps) {
  const [jobPage, setJobPage] = useState(0);
  const [eventPage, setEventPage] = useState(0);
  const loadJobs = useCallback(
    (page: number, signal: AbortSignal) => listJobs(datasetId, page, HISTORY_PAGE_SIZE, signal),
    [datasetId],
  );
  const loadEvents = useCallback(
    (page: number, signal: AbortSignal) => listEvents(datasetId, page, HISTORY_PAGE_SIZE, signal),
    [datasetId],
  );
  const jobs = usePagedList<JobResponse>(loadJobs, jobPage, `${datasetId}|${version}`);
  const events = usePagedList<EventResponse>(loadEvents, eventPage, `${datasetId}|${version}`);

  return (
    <div className="history">
      <section aria-labelledby="jobs-heading">
        <h3 id="jobs-heading">Processing attempts</h3>
        {jobs.kind === 'loading' && <p role="status">Loading attempts…</p>}
        {jobs.kind === 'unavailable' && <p role="alert">Could not read the attempts from the server.</p>}
        {jobs.kind === 'loaded' && jobs.page.items.length === 0 && <p>Not processed yet.</p>}
        {jobs.kind === 'loaded' && jobs.page.items.length > 0 && (
          <>
            <table>
              <thead>
                <tr>
                  <th scope="col">Started</th>
                  <th scope="col">State</th>
                  <th scope="col">Tier</th>
                  <th scope="col">Finished</th>
                  <th scope="col">Error</th>
                </tr>
              </thead>
              <tbody>
                {jobs.page.items.map((job) => (
                  <tr key={job.jobId}>
                    <td>{formatInstant(job.createdAt)}</td>
                    <td>{job.state}</td>
                    <td>{job.storageTier ?? '—'}</td>
                    <td>{formatInstant(job.finishedAt)}</td>
                    <td>{job.diagnostic ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            <Pager label="Attempts" page={jobPage} totalPages={jobs.page.totalPages} onPage={setJobPage} />
          </>
        )}
      </section>
      <section aria-labelledby="events-heading">
        <h3 id="events-heading">Events</h3>
        {events.kind === 'loading' && <p role="status">Loading events…</p>}
        {events.kind === 'unavailable' && <p role="alert">Could not read the events from the server.</p>}
        {events.kind === 'loaded' && (
          <>
            <ol className="events">
              {events.page.items.map((event) => (
                <li key={event.eventId}>
                  <time dateTime={event.occurredAt}>{formatInstant(event.occurredAt)}</time> <strong>{event.type}</strong>
                  {event.payload !== null && Object.keys(event.payload).length > 0 && (
                    <code> {JSON.stringify(event.payload)}</code>
                  )}
                </li>
              ))}
            </ol>
            <Pager label="Events" page={eventPage} totalPages={events.page.totalPages} onPage={setEventPage} />
          </>
        )}
      </section>
    </div>
  );
}
