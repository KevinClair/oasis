import type { CustomRoute, ElegantConstRoute } from '@elegant-router/types';
import { layouts, views } from '../elegant/imports';
import { getRoutePath, transformElegantRoutesToVueRoutes } from '../elegant/transform';

export const ROOT_ROUTE: CustomRoute = {
  name: 'root',
  path: '/',
  redirect: getRoutePath(import.meta.env.VITE_ROUTE_HOME) || '/home',
  meta: {
    title: 'root',
    constant: true
  }
};

/**
 * 登录页为纯前端路由：动态模式下常量路由来自后端菜单表，而菜单表不含登录页，
 * 若不内置会导致启动期（token 失效重置登录态时）login 路由未注册、push 抛 No match 使引导中断。
 */
const LOGIN_ROUTE: ElegantConstRoute = {
  name: 'login',
  path: '/login/:module(pwd-login|code-login|register|reset-pwd|bind-wechat)?',
  component: 'layout.blank$view.login',
  props: true,
  meta: {
    title: 'login',
    i18nKey: 'route.login',
    constant: true,
    hideInMenu: true
  }
};

const NOT_FOUND_ROUTE: CustomRoute = {
  name: 'not-found',
  path: '/:pathMatch(.*)*',
  component: 'layout.blank$view.404',
  meta: {
    title: 'not-found',
    constant: true
  }
};

/** builtin routes, it must be constant and setup in vue-router */
const builtinRoutes: ElegantConstRoute[] = [ROOT_ROUTE, LOGIN_ROUTE, NOT_FOUND_ROUTE];

/** create builtin vue routes */
export function createBuiltinVueRoutes() {
  return transformElegantRoutesToVueRoutes(builtinRoutes, layouts, views);
}
