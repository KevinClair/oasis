import { request } from '../request';

/** get home scheduling overview */
export function fetchGetHomeOverview() {
  return request<Api.Home.HomeOverview>({
    url: '/home/overview',
    method: 'get'
  });
}
