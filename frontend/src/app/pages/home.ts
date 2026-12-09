import { Component, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Account, Api, compact, errorText } from '../api';

@Component({
  selector: 'app-home',
  imports: [RouterLink],
  template: `
    <section class="hero">
      <h1>Your Reels, explained</h1>
      <p class="muted">
        Connect an Instagram Creator or Business account. We track how each reel grows and tell you, in plain
        words, what worked and what to fix next.
      </p>
      <a class="btn primary" [href]="api.loginUrl">Connect Instagram</a>
    </section>

    @if (error()) {
      <div class="alert">{{ error() }}</div>
    }

    @if (accounts().length) {
      <h2>Connected accounts</h2>
      <div class="grid">
        @for (a of accounts(); track a.id) {
          <a class="card link" [routerLink]="['/accounts', a.id]">
            <div class="row">
              <strong>&#64;{{ a.username }}</strong>
              <span class="pill">{{ a.category || 'no category' }}</span>
            </div>
            <div class="muted small">{{ compact(a.followersCount) }} followers · {{ a.mediaCount ?? '–' }} posts</div>
            @if (a.lastSyncError) {
              <div class="small danger">Last sync failed</div>
            }
          </a>
        }
      </div>
    }
  `,
})
export class Home implements OnInit {
  protected api = inject(Api);
  private route = inject(ActivatedRoute);
  protected accounts = signal<Account[]>([]);
  protected error = signal<string | null>(null);
  protected compact = compact;

  ngOnInit() {
    this.error.set(this.route.snapshot.queryParamMap.get('error'));
    this.api.accounts().subscribe({
      next: (a) => this.accounts.set(a),
      error: (e) => this.error.set(errorText(e)),
    });
  }
}
