import { Routes } from '@angular/router';
import { provideIcons } from '@ng-icons/core';
import { ACADEMIC_ICONS, AcademicSources } from './academic-sources';

/** Academic sources in its own lazy chunk, with its icons (route providers are built when the app starts, so they live here). */
export default [{ path: '', component: AcademicSources, providers: [provideIcons(ACADEMIC_ICONS)], title: 'Academic sources · Lexvay' }] satisfies Routes;
