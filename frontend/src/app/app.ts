import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ChatWidget } from './chat-widget';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, ChatWidget],
  template: `
    <nav class="topbar">
      <a routerLink="/" class="brand">Creator Coach</a>
      <span class="muted small">Instagram Reels analytics + AI coach</span>
      <a routerLink="/studio" routerLinkActive="active" class="nav-link">Reel Studio</a>
    </nav>
    <main>
      <router-outlet />
    </main>
    <app-chat-widget />
  `,
})
export class App {}
