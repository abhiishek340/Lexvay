import { Routes } from '@angular/router';
import { provideIcons } from '@ng-icons/core';
import { SOURCES_ICONS, Sources } from './sources';

/** Rules · Sources in its own lazy chunk, with its icons (route providers are built when the app starts, so they live here). */
export default [{ path: '', component: Sources, providers: [provideIcons(SOURCES_ICONS)], title: 'Rule sources · Lexvay' }] satisfies Routes;
