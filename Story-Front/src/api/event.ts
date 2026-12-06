export type EventStatus = 'DRAFT' | 'APPLICATIONS_OPEN' | 'APPLICATIONS_CLOSED' | 'FINISHED';

export interface EventState {
  status: EventStatus;
  close: boolean;
  closed: boolean;
  applicationsOpen: boolean;
  finished: boolean;
}
