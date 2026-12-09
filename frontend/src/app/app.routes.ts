import { Routes } from '@angular/router';
import { AccountPage } from './pages/account';
import { Home } from './pages/home';
import { ReelPage } from './pages/reel';
import { StudioPage } from './pages/studio';
import { StudioEditorPage } from './pages/studio-editor';

export const routes: Routes = [
  { path: '', component: Home, title: 'Creator Coach' },
  { path: 'accounts/:id', component: AccountPage, title: 'Account · Creator Coach' },
  { path: 'reels/:id', component: ReelPage, title: 'Reel · Creator Coach' },
  { path: 'studio', component: StudioPage, title: 'Reel Studio · Creator Coach' },
  { path: 'studio/:id', component: StudioEditorPage, title: 'Edit reel · Reel Studio' },
  { path: '**', redirectTo: '' },
];
