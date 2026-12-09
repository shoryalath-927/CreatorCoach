import { DatePipe } from '@angular/common';
import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Account, Api, BestTime, BriefDto, FeedbackStage, Idea, InspirationResult, ReelSearchResult, ReelSummary, ScriptRequest, ScriptResult, UploadAnalysisResult, age, compact, errorText, pct } from '../api';

const CATEGORIES = ['comedy', 'vlog', 'tech', 'education', 'food', 'fitness', 'fashion', 'beauty', 'music',
  'motivation', 'travel', 'gaming', 'other'];

const NAV_ITEMS = [
  { tab: 'reels',       label: 'Reels',        icon: '🎬' },
  { tab: 'brief',       label: 'Next Brief',   icon: '📋' },
  { tab: 'best-time',   label: 'Best Time',    icon: '⏰' },
  { tab: 'ideas',       label: 'Ideas',        icon: '💡' },
  { tab: 'inspiration', label: 'Inspiration',  icon: '🔍' },
  { tab: 'analyze',     label: 'Analyze',      icon: '📤' },
];

@Component({
  selector: 'app-account',
  imports: [RouterLink, FormsModule, DatePipe],
  template: `
    <a routerLink="/" class="muted small">← All accounts</a>

    @if (account(); as a) {
      <header class="row header">
        <div>
          <h1>&#64;{{ a.username }}</h1>
          <div class="muted">
            {{ compact(a.followersCount) }} followers · last sync
            {{ a.lastSyncedAt ? (a.lastSyncedAt | date: 'd MMM, h:mm a') : 'never' }}
          </div>
        </div>
        <div class="row gap">
          <select [ngModel]="a.category ?? ''" (ngModelChange)="saveCategory($event)" aria-label="Content category">
            <option value="" disabled>Pick category</option>
            @for (c of categories; track c) {
              <option [value]="c">{{ c }}</option>
            }
          </select>
          <button class="btn primary" (click)="sync()" [disabled]="busy()">
            {{ busy() ? 'Syncing…' : 'Sync now' }}
          </button>
        </div>
      </header>
      @if (a.lastSyncError) {
        <div class="alert">Last sync error: {{ a.lastSyncError }}</div>
      }
    }
    @if (message()) { <div class="notice">{{ message() }}</div> }
    @if (error())   { <div class="alert">{{ error() }}</div> }

    <div class="account-layout">

      <!-- ── Sidebar ───────────────────────────────────────────────── -->
      <aside class="sidebar-nav">
        @for (item of navItems; track item.tab) {
          <a [routerLink]="[]" [queryParams]="{tab: item.tab}"
             class="sidebar-link" [class.active]="activeTab() === item.tab">
            <span class="sidebar-icon">{{ item.icon }}</span>
            <span>{{ item.label }}</span>
          </a>
        }
      </aside>

      <!-- ── Content area ──────────────────────────────────────────── -->
      <div class="account-content">

        <!-- REELS -->
        @if (activeTab() === 'reels') {
          <section>
            <div class="row" style="margin-bottom:12px">
              <h2 style="margin:0">Reels</h2>
              <span class="muted small">Median views (latest): {{ compact(medianViews()) }}</span>
            </div>
            @if (!reels().length) {
              <p class="muted">No reels yet. Press "Sync now".</p>
            }
            <div class="reels">
              @for (r of reels(); track r.id) {
                <a class="card link reel" [routerLink]="['/reels', r.id]">
                  @if (r.thumbnailUrl) {
                    <img [src]="r.thumbnailUrl" alt="" loading="lazy" />
                  } @else {
                    <div class="thumb-placeholder"></div>
                  }
                  <div class="reel-body">
                    <div class="caption">{{ r.caption || '(no caption)' }}</div>
                    <div class="small muted">
                      {{ r.postedAt | date: 'd MMM, h:mm a' }}
                      @if (r.latest) { · {{ age(r.latest.hoursSincePost) }} old }
                    </div>
                    <div class="stats">
                      <span><b>{{ compact(r.latest?.views) }}</b> views</span>
                      <span><b>{{ pct(r.latest?.skipRate, 0) }}</b> skip</span>
                      <span><b>{{ compact(r.latest?.shares) }}</b> shares</span>
                      @if (r.reportScore !== null) {
                        <span class="pill" [class.good]="r.reportScore >= 60" [class.bad]="r.reportScore < 40">
                          {{ r.reportScore }}/100
                        </span>
                      }
                      @if (isBreakout(r)) { <span class="pill good">Breakout</span> }
                    </div>
                  </div>
                </a>
              }
            </div>
          </section>
        }

        <!-- NEXT BRIEF -->
        @if (activeTab() === 'brief') {
          @if (feedbackStage(); as fs) {
            <section class="card">
              <div class="row">
                <div>
                  <h2>Next reel brief
                    <span class="stage-badge stage-{{ fs.stage }}">Stage {{ fs.stage }}</span>
                  </h2>
                  <p class="small muted">{{ fs.note }}</p>
                </div>
              </div>
              <div class="brief-topic-row">
                <input type="text" [(ngModel)]="briefTopic" name="briefTopic"
                  placeholder="Topic for next reel (e.g. kubernetes, docker, devops)"
                  style="flex:1" />
                <button class="btn primary" (click)="generateBrief()" [disabled]="busy()">
                  {{ busy() ? 'Thinking…' : 'Generate brief' }}
                </button>
              </div>
              @if (latestBrief(); as b) {
                <div class="brief-body">
                  <div class="row" style="margin-bottom:8px">
                    <span class="pill">{{ b.status }}</span>
                    @if (b.topic) {
                      <span class="pill" style="background:#f3eef8;color:var(--accent-dark)">{{ b.topic }}</span>
                    }
                    @if (b.testingGene) {
                      <span class="small muted">Testing gene: <b>{{ b.testingGene }}</b></span>
                    }
                  </div>

                  @if (b.changed && objectKeys(b.changed).length) {
                    <h3>Changes vs last reel</h3>
                    <div class="diff-grid">
                      @for (k of objectKeys(b.changed); track k) {
                        <span class="diff-gene">{{ k }}</span>
                        <span class="diff-val">→ {{ b.changed[k] }}</span>
                      }
                    </div>
                  }

                  @if (b.hookOptions?.length) {
                    @if (b.status === 'draft') {
                      <h3>Hook options — preview</h3>
                      @for (h of b.hookOptions; track $index; let i = $index) {
                        <div class="hook-option" [class.hook-test]="i === 0">
                          <span class="hook-num">{{ i + 1 }}</span>
                          <span>{{ h }}</span>
                          @if (i === 0 && b.testingGene) { <span class="pill good" style="font-size:11px">test gene</span> }
                        </div>
                      }
                      <button class="btn primary" style="margin-top:14px" (click)="approveBrief(b.id)" [disabled]="busy()">
                        {{ busy() ? 'Saving…' : 'Use this brief — pick a hook →' }}
                      </button>
                    }

                    @if (b.status === 'approved') {
                      <h3>Pick a hook to start your script</h3>
                      <p class="small muted" style="margin-bottom:10px">Click a hook line to select it, then generate your script.</p>
                      @for (h of b.hookOptions; track $index; let i = $index) {
                        <div class="hook-option hook-pickable"
                             [class.hook-test]="i === 0"
                             [class.hook-picked]="selectedHook() === h"
                             (click)="selectedHook.set(h)">
                          <span class="hook-num">{{ i + 1 }}</span>
                          <span style="flex:1">{{ h }}</span>
                          @if (i === 0 && b.testingGene) { <span class="pill good" style="font-size:11px">test gene</span> }
                          @if (selectedHook() === h) { <span class="hook-check">✓</span> }
                        </div>
                      }
                      @if (selectedHook()) {
                        <button class="btn primary" style="margin-top:14px;width:100%" (click)="generateScriptFromBrief(b)" [disabled]="busy()">
                          {{ busy() ? 'Writing script…' : '✍ Generate script → Reel Studio' }}
                        </button>
                      }
                    }
                  } @else {
                    <p class="muted small" style="margin-top:8px">No hook options yet — generate a brief to get AI-written hooks.</p>
                    @if (b.status === 'draft') {
                      <button class="btn primary" style="margin-top:10px" (click)="approveBrief(b.id)" [disabled]="busy()">
                        {{ busy() ? 'Saving…' : 'Use this brief →' }}
                      </button>
                    }
                  }
                </div>
              } @else {
                <p class="muted small">No brief yet. Enter a topic above and click "Generate brief".</p>
              }
            </section>
          }
        }

        <!-- BEST TIME -->
        @if (activeTab() === 'best-time') {
          <section class="card">
            <h2>Best time to post <span class="muted small">({{ bestTime()?.zone }})</span></h2>
            @if (bestTime(); as bt) {
              @if (bt.topWindows.length) {
                <div class="windows">
                  @for (w of bt.topWindows; track w.peakHour; let i = $index) {
                    <div class="window" [class.first]="i === 0">
                      <div class="big">{{ w.postAround }}</div>
                      <div class="small muted">Peak {{ hourLabel(w.peakHour) }}</div>
                      <div class="small">{{ w.reason }}</div>
                    </div>
                  }
                </div>
                <svg class="hours" viewBox="0 0 480 120" role="img" aria-label="Posting score by hour of day">
                  @for (h of bt.hours; track h.hour) {
                    <rect [attr.x]="h.hour * 20 + 2" [attr.y]="100 - h.score * 0.9" width="16"
                          [attr.height]="h.score * 0.9" rx="2" [class.top]="isTop(h.hour)">
                      <title>{{ hourLabel(h.hour) }}: score {{ h.score }}</title>
                    </rect>
                    @if (h.hour % 3 === 0) {
                      <text [attr.x]="h.hour * 20 + 10" y="115" text-anchor="middle">{{ h.hour }}</text>
                    }
                  }
                </svg>
              }
              <p class="small muted">
                {{ bt.note }} Based on {{ bt.daysOfFollowerData }} days of follower activity and {{ bt.reelsUsed }} past reels.
              </p>
            } @else {
              <p class="muted">Loading…</p>
            }
          </section>
        }

        <!-- IDEAS -->
        @if (activeTab() === 'ideas') {
          <section class="card">
            <div class="row">
              <div>
                <h2>New reel ideas</h2>
                <p class="small muted">AI picks fresh angles based on what worked on your account — then generates the full script.</p>
              </div>
              <button class="btn primary" (click)="loadIdeas()" [disabled]="busy()">
                {{ ideasLoading() ? 'Thinking…' : ideas().length ? 'Refresh ideas' : 'Generate ideas' }}
              </button>
            </div>
            @if (ideas().length) {
              <div class="ideas-grid">
                @for (idea of ideas(); track idea.topic; let i = $index) {
                  <div class="idea-card" [class.selected]="selectedIdea() === idea" (click)="selectIdea(idea)">
                    <div class="idea-num">{{ i + 1 }}</div>
                    <div class="idea-body">
                      <div class="idea-title">{{ idea.title }}</div>
                      <div class="idea-hook small muted">{{ idea.hookLine }}</div>
                      <div class="idea-why small muted">{{ idea.why }}</div>
                      <div class="idea-tags">
                        <span class="pill">{{ idea.hookType }}</span>
                        <span class="pill">{{ idea.topic }}</span>
                        <button class="btn small-btn" style="margin-left:4px" title="Get hook options for this topic"
                          (click)="$event.stopPropagation(); goToBriefWithTopic(idea.topic)">Get hooks →</button>
                      </div>
                    </div>
                    @if (selectedIdea() === idea) { <span style="font-size:18px;flex-shrink:0">✓</span> }
                  </div>
                }
              </div>
              @if (selectedIdea(); as idea) {
                <div class="script-form">
                  <h3>Customise "{{ idea.title }}"</h3>
                  <div class="script-fields">
                    <label>Angle / sub-topic
                      <input type="text" [(ngModel)]="scriptReq.angle" name="angle" [placeholder]="idea.angle" />
                    </label>
                    <label>Hook line
                      <input type="text" [(ngModel)]="scriptReq.hookLine" name="hookLine" [placeholder]="idea.hookLine" />
                    </label>
                    <label>Target duration (sec)
                      <input type="number" [(ngModel)]="scriptReq.targetDurationSec" name="dur" min="20" max="90" />
                    </label>
                    <label class="full-col">Key points to cover (one per line)
                      <textarea [(ngModel)]="keyPointsText" name="kp" rows="3"
                        placeholder="What is Docker&#10;How containers differ from VMs&#10;One real failure example"
                        style="width:100%;font:inherit;padding:8px;border:1px solid #e4e2dc;border-radius:8px"></textarea>
                    </label>
                  </div>
                  <div class="row" style="margin-top:12px;gap:8px">
                    <button class="btn primary" (click)="generateScript(idea)" [disabled]="busy()">
                      {{ busy() ? 'Writing script…' : '✍ Generate full script → Reel Studio' }}
                    </button>
                    <button class="btn" (click)="selectedIdea.set(null)">Cancel</button>
                  </div>
                </div>
              }
              @if (scriptResult(); as sr) {
                <div class="notice" style="margin-top:12px">
                  ✓ Script ready: <b>{{ sr.title }}</b> —
                  <a [routerLink]="['/studio', sr.project.id]">Open in Reel Studio →</a>
                </div>
              }
            } @else if (!ideasLoading()) {
              <p class="muted small">Click "Generate ideas" to get 5 fresh reel angles based on your past performance.</p>
            } @else {
              <p class="muted small">Generating ideas…</p>
            }
          </section>
        }

        <!-- INSPIRATION -->
        @if (activeTab() === 'inspiration') {
          <section class="card">
            <h2>Competitor inspiration</h2>
            <p class="small muted">Search Instagram's top public reels by topic — see what's working for other creators.</p>
            <div class="insp-search-row">
              <input type="text" [(ngModel)]="inspirationKeyword" placeholder="e.g. load balancer, kubernetes, docker"
                (keydown.enter)="searchInspiration()" style="flex:1" />
              <button class="btn primary" (click)="searchInspiration()" [disabled]="busy() || !inspirationKeyword.trim()">
                {{ inspirationLoading() ? 'Searching…' : 'Search Instagram' }}
              </button>
            </div>
            @if (inspirationResult(); as r) {
              <div class="insp-tags">
                @for (tag of r.hashtags; track tag) { <span class="insp-tag">{{ tag }}</span> }
              </div>
              @if (r.reels.length === 0) {
                <p class="muted small" style="margin-top:10px">{{ r.note }}</p>
              } @else {
                <div class="insp-grid">
                  @for (reel of r.reels; track reel.id) {
                    <div class="insp-card">
                      @if (reel.thumbnailUrl) {
                        <img [src]="reel.thumbnailUrl" class="insp-thumb" alt="" loading="lazy" />
                      } @else {
                        <div class="insp-thumb insp-thumb-empty">🎬</div>
                      }
                      <div class="insp-body">
                        <div class="insp-caption">{{ reel.captionSnippet || '(no caption)' }}</div>
                        <div class="insp-meta">
                          <span class="pill">{{ reel.hashtag }}</span>
                          @if (reel.permalink) {
                            <a [href]="reel.permalink" target="_blank" rel="noopener" class="insp-link">Open on Instagram ↗</a>
                          }
                        </div>
                      </div>
                    </div>
                  }
                </div>
                <p class="small muted" style="margin-top:8px">{{ r.note }}</p>
              }
            }
          </section>
        }

        <!-- ANALYZE -->
        @if (activeTab() === 'analyze') {
          <section class="card">
            <div class="row">
              <div>
                <h2>Analyze next reel <span class="small muted">— before you post</span></h2>
                <p class="small muted">Upload your draft and get rule violations, improvement tips, and AI feedback based on your past performance.</p>
              </div>
              @if (!uploadOpen()) {
                <button class="btn primary" (click)="uploadOpen.set(true)">Upload reel →</button>
              }
            </div>
            @if (uploadOpen()) {
              <form (ngSubmit)="runUploadAnalysis()">
                <div class="upload-fields">
                  <label class="file-drop" [class.has-file]="uploadFile" (click)="fileInput.click()">
                    <input type="file" accept="video/*" (change)="onFileSelected($event)" hidden #fileInput />
                    @if (uploadFile) {
                      📹 {{ uploadFile.name }} ({{ (uploadFile.size/1024/1024).toFixed(1) }} MB)
                    } @else {
                      <span class="muted">Drop video here or <b>browse</b></span>
                    }
                  </label>
                  <label>Topic
                    <input type="text" [(ngModel)]="uploadMeta.topic" name="topic" placeholder="e.g. docker, ci-cd" />
                  </label>
                  <label class="full-col">Draft caption
                    <textarea [(ngModel)]="uploadMeta.description" name="description" rows="2" placeholder="Paste draft caption…" style="width:100%;font:inherit;padding:8px;border:1px solid #e4e2dc;border-radius:8px"></textarea>
                  </label>
                  <label>Hook style
                    <select [(ngModel)]="uploadMeta.hookType" name="hookType">
                      <option value="">— not sure —</option>
                      <option value="question_setup">Question setup</option>
                      <option value="conflict_first">Conflict first</option>
                      <option value="result_first">Result first</option>
                      <option value="bold_claim">Bold claim</option>
                      <option value="myth_bust">Myth bust</option>
                    </select>
                  </label>
                  <label>First frame
                    <select [(ngModel)]="uploadMeta.firstFrame" name="firstFrame">
                      <option value="">— not sure —</option>
                      <option value="empty">Empty</option>
                      <option value="text_only">Text only</option>
                      <option value="text+visual">Text + visual</option>
                    </select>
                  </label>
                  <label>Cover frame
                    <select [(ngModel)]="uploadMeta.coverFrame" name="coverFrame">
                      <option value="">— not sure —</option>
                      <option value="hook">Hook scene</option>
                      <option value="mid">Middle</option>
                      <option value="end">End</option>
                    </select>
                  </label>
                  <label>Duration (sec)
                    <input type="number" [(ngModel)]="uploadMeta.durationSec" name="durationSec" placeholder="e.g. 45" min="5" max="600" />
                  </label>
                  <label class="checkbox-label">
                    <input type="checkbox" [(ngModel)]="uploadMeta.hasAnswerCard" name="hasAnswerCard" />
                    Has answer card
                  </label>
                  <label class="checkbox-label">
                    <input type="checkbox" [(ngModel)]="uploadMeta.hasConcreteVisual" name="hasConcreteVisual" />
                    Has concrete visual
                  </label>
                </div>
                <div class="row" style="margin-top:12px;gap:8px">
                  <button class="btn primary" type="submit" [disabled]="!uploadFile || busy()">
                    {{ busy() ? 'Analyzing…' : 'Analyze this reel' }}
                  </button>
                  <button class="btn" type="button" (click)="uploadOpen.set(false); uploadResult.set(null)">Cancel</button>
                </div>
              </form>
              @if (uploadResult(); as r) {
                <div class="upload-results">
                  @if (r.detected; as d) {
                    <div class="detected-row">
                      <span class="detected-label">Auto-detected from video</span>
                      @if (d.durationSec) { <span class="detected-chip">⏱ {{ d.durationSec!.toFixed(0) }}s</span> }
                      @if (d.width && d.height) {
                        <span class="detected-chip" [class.detected-warn]="d.width > d.height">
                          {{ d.width }}×{{ d.height }}{{ d.width > d.height ? ' ⚠ not vertical' : '' }}
                        </span>
                      }
                      @if (d.firstFrameDensity) { <span class="detected-chip">🖼 {{ d.firstFrameDensity }}</span> }
                      @if (d.firstFrameDescription) {
                        <div class="detected-desc small muted" style="margin-top:4px;grid-column:1/-1">
                          AI saw: "{{ d.firstFrameDescription }}"
                        </div>
                      }
                    </div>
                  }
                  <div class="upload-verdict {{ r.critique.ok ? 'verdict-ok' : 'verdict-blocked' }}">
                    {{ r.critique.ok ? '✓ No hard violations — ready to post' : '✗ Fix before posting: ' + r.critique.violations.length + ' violation(s)' }}
                  </div>
                  @if (r.improvements.length) {
                    <h3>What to fix</h3>
                    <div class="upload-improvements">
                      @for (imp of r.improvements; track imp.area) {
                        <div class="upload-imp">
                          <div class="imp-area">{{ imp.area }}</div>
                          <div class="imp-change">
                            <span class="imp-current">{{ imp.current }}</span>
                            <span class="muted">→</span>
                            <span class="imp-target">{{ imp.target }}</span>
                          </div>
                          <div class="imp-why small muted">{{ imp.why.slice(0, 120) }}</div>
                        </div>
                      }
                    </div>
                  }
                  @if (r.critique.predicted; as p) {
                    <h3>Predicted performance</h3>
                    <div class="pred-row">
                      <div class="pred-item"><div class="pred-num">{{ (p.skip*100).toFixed(0) }}%</div><div class="small muted">skip</div></div>
                      <div class="pred-item"><div class="pred-num">{{ (p.completion*100).toFixed(0) }}%</div><div class="small muted">completion</div></div>
                      <div class="pred-item"><div class="pred-num">{{ (p.saveRate*100).toFixed(1) }}%</div><div class="small muted">save rate</div></div>
                      <div class="pred-item" [class.good]="p.score>=55" [class.bad]="p.score<35">
                        <div class="pred-num big">{{ p.score.toFixed(0) }}</div><div class="small muted">predicted score</div>
                      </div>
                    </div>
                  }
                  @if (r.aiSuggestions) {
                    <h3>AI coach</h3>
                    <div class="ai-suggestions">{{ r.aiSuggestions }}</div>
                  }
                  @if (r.postingInsights; as pi) {
                    <div class="insights-block">
                      <h3 style="margin-bottom:10px">📊 Based on your {{ pi.reelsAnalyzed }} past reels</h3>
                      @if (pi.bestTimes.length) {
                        <div class="insight-section">
                          <div class="insight-label">🕐 Best times to post (IST)</div>
                          <div class="insight-chips">
                            @for (w of pi.bestTimes; track w.postAround) {
                              <div class="insight-time">
                                <span class="insight-time-val">{{ w.postAround }}</span>
                                <span class="small muted">score {{ w.score.toFixed(0) }}</span>
                                @if (w.reason) { <span class="small muted" style="font-size:11px">{{ w.reason }}</span> }
                              </div>
                            }
                          </div>
                        </div>
                      }
                      @if (pi.bestDurationBucket || pi.bestHookStyle) {
                        <div class="insight-section">
                          <div class="insight-label">⚡ Your top performers use</div>
                          <div class="insight-chips">
                            @if (pi.bestDurationBucket) { <span class="insight-chip-green">{{ pi.bestDurationBucket }} duration</span> }
                            @if (pi.bestHookStyle) { <span class="insight-chip-green">{{ pi.bestHookStyle.replace('_', ' ') }} hook</span> }
                          </div>
                        </div>
                      }
                      @if (pi.topHashtags.length) {
                        <div class="insight-section">
                          <div class="insight-label"># Hashtags from your best reels</div>
                          <div class="hashtag-grid">
                            @for (h of pi.topHashtags; track h.tag) {
                              <div class="hashtag-item">
                                <span class="hashtag-tag">{{ h.tag }}</span>
                                <span class="hashtag-stat small muted">{{ compact(h.avgViews24h) }} avg · {{ h.reelCount }} reels</span>
                              </div>
                            }
                          </div>
                          <div class="small muted" style="margin-top:6px">Sorted by avg 24h views on reels that used each tag</div>
                        </div>
                      }
                      @if (!pi.bestTimes.length && !pi.topHashtags.length) {
                        <p class="small muted">{{ pi.note }}</p>
                      }
                    </div>
                  }
                </div>
              }
            }
          </section>
        }

      </div><!-- /account-content -->
    </div><!-- /account-layout -->
  `,
})
export class AccountPage implements OnInit {
  /** Route param, bound via withComponentInputBinding(). */
  id = input.required<string>();

  private api = inject(Api);
  private route = inject(ActivatedRoute);
  protected categories = CATEGORIES;
  protected navItems = NAV_ITEMS;
  protected account = signal<Account | null>(null);
  protected reels = signal<ReelSummary[]>([]);
  protected bestTime = signal<BestTime | null>(null);
  protected activeTab = signal<string>('reels');
  private router = inject(Router);
  protected feedbackStage = signal<FeedbackStage | null>(null);
  protected latestBrief = signal<BriefDto | null>(null);
  protected ideas = signal<Idea[]>([]);
  protected ideasLoading = signal(false);
  protected selectedIdea = signal<Idea | null>(null);
  protected scriptResult = signal<ScriptResult | null>(null);
  protected keyPointsText = '';
  protected scriptReq: Partial<ScriptRequest> = { targetDurationSec: 45 };
  protected briefTopic = '';
  protected selectedHook = signal<string | null>(null);
  protected inspirationKeyword = '';
  protected inspirationLoading = signal(false);
  protected inspirationResult = signal<InspirationResult | null>(null);
  protected uploadOpen = signal(false);
  protected uploadResult = signal<UploadAnalysisResult | null>(null);
  protected uploadFile: File | null = null;
  protected uploadMeta: {
    topic: string; description: string; hookType: string; firstFrame: string;
    coverFrame: string; durationSec: number | null; hasAnswerCard: boolean; hasConcreteVisual: boolean;
  } = { topic: '', description: '', hookType: '', firstFrame: '', coverFrame: '', durationSec: null, hasAnswerCard: false, hasConcreteVisual: false };
  protected busy = signal(false);
  protected message = signal<string | null>(null);
  protected error = signal<string | null>(null);
  protected compact = compact;
  protected pct = pct;
  protected age = age;
  protected objectKeys = Object.keys as (o: object) => string[];

  protected medianViews = computed(() => {
    const v = this.reels().map((r) => r.latest?.views).filter((x): x is number => x != null).sort((a, b) => a - b);
    if (!v.length) return null;
    const m = Math.floor(v.length / 2);
    return v.length % 2 ? v[m] : (v[m - 1] + v[m]) / 2;
  });

  private get accountId() {
    return Number(this.id());
  }

  ngOnInit() {
    this.route.queryParamMap.subscribe(params => {
      this.activeTab.set(params.get('tab') ?? 'reels');
    });
    this.load();
    this.api.feedbackStage().subscribe({ next: (s) => this.feedbackStage.set(s), error: () => {} });
    this.api.latestBrief(this.accountId).subscribe({
      next: (bs) => this.latestBrief.set(bs[0] ?? null),
      error: () => {},
    });
  }

  load() {
    const fail = (e: unknown) => this.error.set(errorText(e));
    this.api.account(this.accountId).subscribe({ next: (a) => this.account.set(a), error: fail });
    this.api.reels(this.accountId).subscribe({ next: (r) => this.reels.set(r), error: fail });
    this.api.bestTime(this.accountId).subscribe({ next: (b) => this.bestTime.set(b), error: fail });
  }

  generateBrief() {
    this.busy.set(true);
    const topic = this.briefTopic.trim() || undefined;
    this.api.generateBrief(this.accountId, topic).subscribe({
      next: (b) => { this.latestBrief.set(b); this.busy.set(false); },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  searchInspiration() {
    const kw = this.inspirationKeyword.trim();
    if (!kw) return;
    this.inspirationLoading.set(true);
    this.inspirationResult.set(null);
    this.api.inspiration(this.accountId, kw).subscribe({
      next: (r) => { this.inspirationResult.set(r); this.inspirationLoading.set(false); },
      error: (e) => { this.error.set(errorText(e)); this.inspirationLoading.set(false); },
    });
  }

  loadIdeas() {
    this.ideasLoading.set(true);
    this.api.ideas(this.accountId).subscribe({
      next: (ideas) => { this.ideas.set(ideas); this.ideasLoading.set(false); },
      error: (e) => { this.error.set(errorText(e)); this.ideasLoading.set(false); },
    });
  }

  selectIdea(idea: Idea) {
    this.selectedIdea.set(idea);
    this.scriptReq = {
      topic: idea.topic,
      angle: idea.angle,
      hookType: idea.hookType,
      hookLine: idea.hookLine,
      targetDurationSec: 45,
      accountId: this.accountId,
    };
    this.keyPointsText = '';
    this.scriptResult.set(null);
  }

  generateScript(idea: Idea) {
    this.busy.set(true);
    const req: ScriptRequest = {
      topic: this.scriptReq.topic ?? idea.topic,
      angle: this.scriptReq.angle ?? idea.angle,
      hookType: this.scriptReq.hookType ?? idea.hookType,
      hookLine: this.scriptReq.hookLine ?? idea.hookLine,
      keyPoints: this.keyPointsText.split('\n').map(s => s.trim()).filter(s => s.length > 0),
      targetDurationSec: this.scriptReq.targetDurationSec ?? 45,
      accountId: this.accountId,
    };
    this.api.generateScript(req).subscribe({
      next: (r) => {
        this.scriptResult.set(r);
        this.busy.set(false);
      },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  onFileSelected(e: Event) {
    const f = (e.target as HTMLInputElement).files?.[0];
    if (f) this.uploadFile = f;
  }

  runUploadAnalysis() {
    if (!this.uploadFile) return;
    this.busy.set(true);
    this.uploadResult.set(null);
    const form = new FormData();
    form.append('file', this.uploadFile);
    if (this.uploadMeta.topic) form.append('topic', this.uploadMeta.topic);
    if (this.uploadMeta.description) form.append('description', this.uploadMeta.description);
    if (this.uploadMeta.hookType) form.append('hookType', this.uploadMeta.hookType);
    if (this.uploadMeta.firstFrame) form.append('firstFrame', this.uploadMeta.firstFrame);
    if (this.uploadMeta.coverFrame) form.append('coverFrame', this.uploadMeta.coverFrame);
    if (this.uploadMeta.durationSec) form.append('durationSec', String(this.uploadMeta.durationSec));
    form.append('hasAnswerCard', String(this.uploadMeta.hasAnswerCard));
    form.append('hasConcreteVisual', String(this.uploadMeta.hasConcreteVisual));
    form.append('accountId', String(this.accountId));
    this.api.uploadAnalyze(form).subscribe({
      next: (r) => { this.uploadResult.set(r); this.busy.set(false); },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  approveBrief(id: number) {
    this.busy.set(true);
    this.api.approveBrief(id).subscribe({
      next: (b) => {
        this.latestBrief.set(b);
        this.busy.set(false);
        // Auto-select the first hook so the user can immediately generate a script
        const hooks = b.hookOptions as unknown as string[];
        if (hooks?.length) this.selectedHook.set(hooks[0]);
      },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  goToBriefWithTopic(topic: string) {
    this.briefTopic = topic;
    this.selectedHook.set(null);
    this.router.navigate([], { queryParams: { tab: 'brief' }, replaceUrl: false });
  }

  goToTab(tab: string) {
    this.router.navigate([], { queryParams: { tab }, replaceUrl: false });
  }

  generateScriptFromBrief(brief: BriefDto) {
    const hook = this.selectedHook();
    if (!hook) return;
    this.busy.set(true);
    this.error.set(null);
    const genome = brief.genome as Record<string, unknown>;
    const req: ScriptRequest = {
      topic:            brief.topic ?? (genome?.['topic'] as string) ?? 'general',
      angle:            brief.topic ?? 'general',
      hookType:         (genome?.['hook_type'] as string) ?? 'question_setup',
      hookLine:         hook,
      keyPoints:        [],
      targetDurationSec: this.durationFromBucket(genome?.['length_bucket'] as string),
      accountId:        this.accountId,
    };
    this.api.generateScript(req).subscribe({
      next: (r) => { this.busy.set(false); this.router.navigate(['/studio', r.project.id]); },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  private durationFromBucket(bucket: string | undefined): number {
    if (!bucket) return 45;
    if (bucket.includes('20')) return 20;
    if (bucket.includes('35')) return 30;
    if (bucket.includes('50')) return 45;
    if (bucket.includes('75')) return 60;
    return 75;
  }

  sync() {
    this.busy.set(true);
    this.error.set(null);
    this.api.sync(this.accountId).subscribe({
      next: (r) => {
        this.busy.set(false);
        if (r.error) this.error.set(r.error);
        this.message.set(`Found ${r.reelsSeen} reels (${r.newReels} new), took ${r.snapshotsTaken} snapshots.`);
        this.load();
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorText(e));
      },
    });
  }

  saveCategory(category: string) {
    this.api.updateAccount(this.accountId, category).subscribe({
      next: (a) => this.account.set(a),
      error: (e) => this.error.set(errorText(e)),
    });
  }

  isBreakout(r: ReelSummary) {
    const med = this.medianViews();
    return med != null && med > 0 && (r.latest?.views ?? 0) >= med * 3;
  }

  isTop(hour: number) {
    return this.bestTime()?.topWindows.some((w) => w.peakHour === hour) ?? false;
  }

  hourLabel(h: number) {
    const suffix = h < 12 ? 'am' : 'pm';
    const hh = h % 12 === 0 ? 12 : h % 12;
    return `${hh} ${suffix}`;
  }
}
