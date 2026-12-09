import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AnalysisCard, Api, GenomeDto, ImprovementReport, ReelDetail, Signal, age, compact, errorText, pct } from '../api';
import { ProjectSummary, StudioApi } from '../studio-api';

interface Card {
  label: string;
  value: string;
  usual: string;
  signal?: Signal;
}

@Component({
  selector: 'app-reel',
  imports: [RouterLink, FormsModule, DatePipe, DecimalPipe],
  template: `
    @if (detail(); as d) {
      <a [routerLink]="['/accounts', d.reel.accountId]" class="muted small">← Back to reels</a>

      <header class="reel-head">
        @if (d.reel.thumbnailUrl) {
          <img [src]="d.reel.thumbnailUrl" alt="" />
        }
        <div>
          <p class="caption-full">{{ d.reel.caption || '(no caption)' }}</p>
          <div class="muted small">
            Posted {{ d.reel.postedAt | date: 'd MMM y, h:mm a' }}
            @if (d.benchmark) { · {{ age(d.benchmark.ageHours) }} old }
            @if (d.reel.permalink) { · <a [href]="d.reel.permalink" target="_blank" rel="noopener">Open on Instagram</a> }
            @for (p of studioProjects(); track p.id) {
              · <a [routerLink]="['/studio', p.id]">Made in Reel Studio</a>
            }
          </div>
          <div class="row gap top-gap">
            <label class="small">
              Reel length (sec)
              <input type="number" min="1" max="900" [(ngModel)]="duration" (change)="saveDuration()" />
            </label>
            <button class="btn" (click)="refresh()" [disabled]="busy()">Refresh numbers</button>
          </div>
        </div>
      </header>

      @if (error()) {
        <div class="alert">{{ error() }}</div>
      }

      @if (d.benchmark; as b) {
        <p class="muted small">
          Compared with your last {{ b.peerCount }} reels at the same age.
          @if (b.peerCount < 3) { Sync more reels for a fairer comparison. }
        </p>
      }
      <div class="metrics">
        @for (c of cards(); track c.label) {
          <div class="metric" [class.good]="c.signal?.verdict === 'STRONG'" [class.bad]="c.signal?.verdict === 'WEAK'">
            <div class="small muted">{{ c.label }}</div>
            <div class="big">{{ c.value }}</div>
            <div class="small muted">usual: {{ c.usual }}</div>
          </div>
        }
      </div>

      <section class="card">
        <h2>Growth</h2>
        @if (chart(); as ch) {
          <svg class="growth" viewBox="0 0 600 200" role="img" aria-label="Views over time since posting">
            <line x1="40" y1="170" x2="590" y2="170" class="axis" />
            <polyline [attr.points]="ch.points" class="line" />
            @for (p of ch.dots; track $index) {
              <circle [attr.cx]="p.x" [attr.cy]="p.y" r="3.5" class="dot">
                <title>{{ p.label }}</title>
              </circle>
              <text [attr.x]="p.x" y="188" text-anchor="middle">{{ p.age }}</text>
            }
            <text x="40" y="20">{{ ch.max }}</text>
          </svg>
        } @else {
          <p class="muted">Growth curve appears after two or more snapshots.</p>
        }
      </section>

      <section class="card report">
        <div class="row">
          <h2>Coach report</h2>
          <button class="btn primary" (click)="generate()" [disabled]="busy() || !d.benchmark">
            {{ busy() ? 'Working…' : d.report ? 'Regenerate' : 'Generate report' }}
          </button>
        </div>
        @if (d.report; as r) {
          <div class="row score-row">
            <div class="score" [class.good]="r.overallScore >= 60" [class.bad]="r.overallScore < 40">
              {{ r.overallScore }}
            </div>
            <p>{{ r.summary }}</p>
          </div>
          <div class="cols">
            <div>
              <h3 class="good-text">What worked</h3>
              @for (p of r.strongPoints; track $index) {
                <div class="point"><b>{{ p.title }}</b><br />{{ p.detail }}</div>
              } @empty {
                <p class="muted small">Nothing stood out above your usual yet.</p>
              }
            </div>
            <div>
              <h3 class="bad-text">What to fix</h3>
              @for (p of r.weakPoints; track $index) {
                <div class="point"><b>{{ p.title }}</b><br />{{ p.detail }}</div>
              } @empty {
                <p class="muted small">No weak spots compared with your usual.</p>
              }
            </div>
          </div>
          <div class="next"><b>Try next:</b> {{ r.nextAction }}</div>
          <div class="small muted">
            {{ r.source === 'ai' ? 'AI report (' + r.model + ')' : 'Rules-based report' }} ·
            based on numbers at {{ r.basedOnHours | number: '1.0-0' }}h · {{ r.createdAt | date: 'd MMM, h:mm a' }}
          </div>
        } @else {
          <p class="muted">No report yet. Generate one to see strong and weak points.</p>
        }
      </section>

      <!-- ── Improvement report ────────────────────────────────────────── -->
      @if (improvements(); as imp) {
        <section class="card impr-card">
          <div class="impr-summary row">
            <div>
              <h2>vs. previous reel
                <span class="score-delta" [class.up]="imp.scoreDelta > 0" [class.down]="imp.scoreDelta < 0">
                  {{ imp.scoreDelta > 0 ? '+' : '' }}{{ imp.scoreDelta > 0 || imp.scoreDelta < 0 ? imp.scoreDelta + ' pts' : '' }}
                </span>
              </h2>
              <p class="small muted">{{ imp.summary }}</p>
            </div>
          </div>
          <div class="impr-rules">
            @for (r of imp.rules; track r.ruleId) {
              <div class="impr-rule {{ r.status }}">
                <span class="impr-icon">{{ r.status === 'fixed' ? '✓' : r.status === 'still_broken' ? '✗' : '!' }}</span>
                <span class="rule-tag">{{ r.ruleId }}</span>
                <span class="small">{{ r.statement.slice(0, 70) }}{{ r.statement.length > 70 ? '…' : '' }}</span>
              </div>
            }
          </div>
        </section>
      }

      <!-- ── Compact summary row ────────────────────────────────────────── -->
      <div class="summary-row">
        <!-- Analysis compact card -->
        <div class="summary-card" [class.clickable]="analysis()" (click)="analysis() ? openDrawer('analysis') : null">
          @if (analysis(); as a) {
            <svg viewBox="0 0 48 48" width="48" height="48" class="ring-sm" aria-hidden="true">
              @for (seg of scoreSegmentsSmall(a); track $index) {
                <path [attr.d]="seg.d" [attr.fill]="seg.color" />
              }
              <circle cx="24" cy="24" r="13" fill="white"/>
              <text x="24" y="28" text-anchor="middle" font-size="11" font-weight="700">{{ a.verdict.score }}</text>
            </svg>
            <div class="summary-text">
              <div class="summary-label">Feedback analysis · {{ a.analysed_at_hours }}h</div>
              <div class="summary-headline">{{ a.verdict.headline }}</div>
              <div class="summary-pills">
                @for (s of a.funnel.slice(0,3); track s.stage) {
                  <span class="pill {{ s.status }}">{{ s.label }}: {{ fmtFunnel(s) }}</span>
                }
              </div>
            </div>
            <div class="summary-actions">
              <button class="btn" (click)="$event.stopPropagation(); runAnalysis()" [disabled]="busy()">↺</button>
              <span class="drawer-caret">›</span>
            </div>
          } @else {
            <div class="summary-text">
              <div class="summary-label">Feedback analysis</div>
              <div class="summary-headline muted">No analysis yet</div>
            </div>
            <button class="btn primary" (click)="$event.stopPropagation(); runAnalysis()" [disabled]="busy()">
              {{ busy() ? '…' : 'Run' }}
            </button>
          }
        </div>

        <!-- Genome compact card -->
        <div class="summary-card clickable" (click)="openDrawer('genome')">
          <div class="genome-completeness-sm">
            <span class="completeness-num">{{ genomeFilled() }}</span>
            <span class="small muted">/9 genes</span>
          </div>
          <div class="summary-text">
            <div class="summary-label">Reel genome</div>
            <div class="genome-tags-sm">
              @if (gf.hookType) { <span class="chip">{{ gf.hookType }}</span> }
              @if (gf.firstFrameDensity) { <span class="chip">frame:{{ gf.firstFrameDensity }}</span> }
              @if (gf.coverFrame) { <span class="chip">cover:{{ gf.coverFrame }}</span> }
              @if (!gf.hookType && !gf.firstFrameDensity) { <span class="muted small">No genes tagged yet</span> }
            </div>
          </div>
          <span class="drawer-caret">›</span>
        </div>
      </div>

      <!-- ── Right drawer ───────────────────────────────────────────────── -->
      @if (drawer()) {
        <div class="drawer-backdrop" (click)="closeDrawer()"></div>
        <aside class="drawer-panel">
          <div class="drawer-header">
            <h2>{{ drawer() === 'analysis' ? 'Feedback analysis' : 'Reel genome' }}</h2>
            <button class="icon-btn drawer-close" (click)="closeDrawer()">✕</button>
          </div>
          <div class="drawer-body">

            @if (drawer() === 'analysis') {
              <div class="drawer-toolbar row">
                <span class="small muted">{{ analysis()?.analysed_at_hours }}h snapshot · {{ tierLabel(analysis()?.verdict?.benchmark_tier ?? '') }}</span>
                <button class="btn" (click)="runAnalysis()" [disabled]="busy()">Re-run</button>
              </div>

              @if (analysis(); as a) {
                <!-- Verdict -->
                <div class="verdict-row">
                  <svg viewBox="0 0 80 80" width="80" height="80" class="score-ring" aria-hidden="true">
                    @for (seg of scoreSegments(a); track $index) {
                      <path [attr.d]="seg.d" [attr.fill]="seg.color" />
                    }
                    <circle cx="40" cy="40" r="22" fill="white" />
                    <text x="40" y="45" text-anchor="middle" font-size="18" font-weight="700">{{ a.verdict.score }}</text>
                  </svg>
                  <div class="verdict-text">
                    <p class="verdict-headline">{{ a.verdict.headline }}</p>
                    <div class="part-bars">
                      <span class="part-label">Hook</span>
                      <div class="part-track"><div class="part-fill" [style.width]="(a.verdict.parts.hook/25*100)+'%'" [class]="partColor(a.verdict.parts.hook,25)"></div></div>
                      <span class="part-val">{{ a.verdict.parts.hook }}/25</span>
                      <span class="part-label">Hold</span>
                      <div class="part-track"><div class="part-fill" [style.width]="(a.verdict.parts.hold/30*100)+'%'" [class]="partColor(a.verdict.parts.hold,30)"></div></div>
                      <span class="part-val">{{ a.verdict.parts.hold }}/30</span>
                      <span class="part-label">Value</span>
                      <div class="part-track"><div class="part-fill" [style.width]="(a.verdict.parts.value/35*100)+'%'" [class]="partColor(a.verdict.parts.value,35)"></div></div>
                      <span class="part-val">{{ a.verdict.parts.value }}/35</span>
                    </div>
                  </div>
                </div>

                <h3>Funnel</h3>
                <div class="funnel-table">
                  @for (s of a.funnel; track s.stage) {
                    <span class="funnel-label">{{ s.label }}</span>
                    <div class="funnel-track"><div class="funnel-fill {{ s.status }}" [style.width]="funnelPct(s, a.funnel)+'%'"></div></div>
                    <span class="funnel-val">{{ fmtFunnel(s) }}</span>
                    <span class="funnel-ref small muted">{{ s.ref != null ? 'ref ' + fmtFunnelVal(s.stage, s.ref) : '' }}</span>
                  }
                </div>

                @if (a.dropoff.length_sec) {
                  <h3>Where they left</h3>
                  <svg class="timeline-svg" [attr.viewBox]="'0 0 ' + timelineW + ' 60'" role="img">
                    <line x1="20" y1="20" [attr.x2]="timelineW-10" y2="20" stroke="#ddd" stroke-width="4" stroke-linecap="round"/>
                    @for (m of a.dropoff.markers; track $index) {
                      @let tx = markerX(m.t, a.dropoff.length_sec!);
                      <circle [attr.cx]="tx" cy="20" r="5" fill="#888"/>
                      <text [attr.x]="tx" y="38" text-anchor="middle" font-size="9" fill="#555">{{ m.t }}s</text>
                      <text [attr.x]="tx" y="50" text-anchor="middle" font-size="8" fill="#888">{{ m.label }}</text>
                    }
                    @for (p of a.dropoff.payoffs; track $index) {
                      @let tx = markerX(p.t, a.dropoff.length_sec!);
                      <circle [attr.cx]="tx" cy="20" r="6" fill="#c0392b" opacity="0.8"/>
                      <text [attr.x]="tx" y="38" text-anchor="middle" font-size="9" fill="#c0392b">{{ p.t }}s</text>
                      <text [attr.x]="tx" y="50" text-anchor="middle" font-size="8" fill="#c0392b">{{ p.label }}</text>
                    }
                  </svg>
                }

                @if (a.fixes.length) {
                  <h3>Top fixes</h3>
                  @for (f of a.fixes; track f.rule) {
                    <div class="fix-card {{ f.severity }}">
                      <div class="fix-header row">
                        <span class="rule-tag">{{ f.rule }}</span>
                        <span class="sev-chip {{ f.severity }}">{{ f.severity }}</span>
                        @for (ev of f.evidence; track $index) { <span class="ev-chip">{{ ev }}</span> }
                      </div>
                      <p class="fix-text">{{ f.fix }}</p>
                    </div>
                  }
                }

                @if (a.keep.length) {
                  <h3>Keep doing</h3>
                  <div class="keep-chips">
                    @for (k of a.keep; track $index) { <span class="chip keep-chip">{{ k }}</span> }
                  </div>
                }

                @if (a.critic_vs_reality.length) {
                  <h3>Critic vs reality</h3>
                  <div class="cvr-table">
                    @for (c of a.critic_vs_reality; track c.stage) {
                      <span class="cvr-label">{{ c.stage }}</span>
                      <div class="cvr-bar-wrap">
                        <div class="cvr-real" [style.width]="cvrPct(c.real, c.stage)+'%'"></div>
                        @if (c.predicted != null) { <div class="cvr-pred" [style.left]="cvrPct(c.predicted, c.stage)+'%'"></div> }
                      </div>
                      <span class="cvr-val">
                        {{ fmtCvr(c.real, c.stage) }}
                        @if (c.predicted != null) { <span class="muted"> / pred {{ fmtCvr(c.predicted, c.stage) }}</span> }
                        @else { <span class="muted small"> {{ c['note'] }}</span> }
                      </span>
                    }
                  </div>
                }
              }
            }

            @if (drawer() === 'genome') {
              <form class="genome-form" (ngSubmit)="saveGenome()">
                <label>Hook type
                  <select [(ngModel)]="gf.hookType" name="hookType">
                    <option value="">— not set —</option>
                    @for (o of hookTypes; track o) { <option [value]="o">{{ o }}</option> }
                  </select>
                </label>
                <label>First frame
                  <select [(ngModel)]="gf.firstFrameDensity" name="firstFrameDensity">
                    <option value="">— not set —</option>
                    @for (o of frameDensities; track o) { <option [value]="o">{{ o }}</option> }
                  </select>
                </label>
                <label>Cover frame
                  <select [(ngModel)]="gf.coverFrame" name="coverFrame">
                    <option value="">— not set —</option>
                    @for (o of coverFrames; track o) { <option [value]="o">{{ o }}</option> }
                  </select>
                </label>
                <label>Payoff position (0–1)
                  <input type="number" step="0.01" min="0" max="1" [(ngModel)]="gf.payoffPosition" name="payoffPosition" placeholder="e.g. 0.4" />
                </label>
                <label>Payoff time (sec)
                  <input type="number" step="0.5" min="0" [(ngModel)]="gf.payoffSec" name="payoffSec" placeholder="e.g. 26" />
                </label>
                <label>Concepts / reel
                  <select [(ngModel)]="gf.conceptsPerReel" name="conceptsPerReel">
                    <option value="">— not set —</option>
                    <option value="1">1</option><option value="2">2</option><option value="3">3+</option>
                  </select>
                </label>
                <label>Share trigger
                  <select [(ngModel)]="gf.shareTrigger" name="shareTrigger">
                    <option value="">— not set —</option>
                    @for (o of shareTriggers; track o) { <option [value]="o">{{ o }}</option> }
                  </select>
                </label>
                <label>Voice pace (wps)
                  <input type="number" step="0.1" min="0" [(ngModel)]="gf.voicePaceWps" name="voicePaceWps" placeholder="e.g. 3.0" />
                </label>
                <label>Topic
                  <input type="text" [(ngModel)]="gf.topic" name="topic" placeholder="e.g. cicd" />
                </label>
                <label class="checkbox-label">
                  <input type="checkbox" [(ngModel)]="gf.hasConcreteVisual" name="hasConcreteVisual" />
                  Concrete visual (cube, red failure screen)
                </label>
                <label class="checkbox-label">
                  <input type="checkbox" [(ngModel)]="gf.hasAnswerCard" name="hasAnswerCard" />
                  Answer card (interview-ready answer shown)
                </label>
                <button class="btn primary" type="submit" [disabled]="busy()">Save genome</button>
                @if (genomeMsg()) { <span class="small muted">{{ genomeMsg() }}</span> }
              </form>
            }

          </div>
        </aside>
      }

    } @else if (error()) {
      <div class="alert">{{ error() }}</div>
    } @else {
      <p class="muted">Loading…</p>
    }
  `,
})
export class ReelPage implements OnInit {
  id = input.required<string>();

  private api = inject(Api);
  private studio = inject(StudioApi);
  protected studioProjects = signal<ProjectSummary[]>([]);
  protected detail = signal<ReelDetail | null>(null);
  protected analysis = signal<AnalysisCard | null>(null);
  protected improvements = signal<ImprovementReport | null>(null);
  protected drawer = signal<string | null>(null);
  protected busy = signal(false);
  protected error = signal<string | null>(null);
  protected genomeMsg = signal<string | null>(null);
  protected duration: number | null = null;
  protected age = age;

  // Genome form fields
  protected gf: Partial<GenomeDto> = {};
  protected readonly hookTypes = ['question_setup','conflict_first','bold_claim','result_first','myth_bust'];
  protected readonly frameDensities = ['empty','text_only','text+visual'];
  protected readonly coverFrames = ['hook','mid','end'];
  protected readonly shareTriggers = ['none','tag_a_friend','send_to_someone'];
  protected readonly timelineW = 400;

  private get reelId() {
    return Number(this.id());
  }

  protected cards = computed<Card[]>(() => {
    const b = this.detail()?.benchmark;
    if (!b) return [];
    const sig = (k: string) => b.signals.find((s) => s.metric === k);
    const sec = (n: number | null) => (n == null ? '–' : `${n.toFixed(1)}s`);
    return [
      { label: 'Views', value: compact(b.reel.views), usual: compact(b.peerMedian.views), signal: sig('views') },
      { label: 'Reach', value: compact(b.reel.reach), usual: compact(b.peerMedian.reach) },
      { label: '3-sec skip rate', value: pct(b.reel.skipRate, 0), usual: pct(b.peerMedian.skipRate, 0), signal: sig('skipRate') },
      { label: 'Avg watch time', value: sec(b.reel.avgWatchSec), usual: sec(b.peerMedian.avgWatchSec), signal: sig('avgWatchSec') },
      { label: 'Watch completion', value: pct(b.reel.completionRate, 0), usual: pct(b.peerMedian.completionRate, 0), signal: sig('completionRate') },
      { label: 'Share rate', value: pct(b.reel.shareRate, 2), usual: pct(b.peerMedian.shareRate, 2), signal: sig('shareRate') },
      { label: 'Save rate', value: pct(b.reel.saveRate, 2), usual: pct(b.peerMedian.saveRate, 2), signal: sig('saveRate') },
      { label: 'Engagement', value: pct(b.reel.engagementRate), usual: pct(b.peerMedian.engagementRate), signal: sig('engagementRate') },
    ];
  });

  protected chart = computed(() => {
    const snaps = (this.detail()?.snapshots ?? []).filter((s) => s.views != null);
    if (snaps.length < 2) return null;
    const maxH = Math.max(...snaps.map((s) => s.hoursSincePost), 1);
    const maxV = Math.max(...snaps.map((s) => s.views!), 1);
    const dots = snaps.map((s) => ({
      x: 40 + (s.hoursSincePost / maxH) * 540,
      y: 170 - (s.views! / maxV) * 140,
      age: age(s.hoursSincePost),
      label: `${age(s.hoursSincePost)}: ${compact(s.views)} views`,
    }));
    return { dots, points: dots.map((d) => `${d.x},${d.y}`).join(' '), max: compact(maxV) };
  });

  ngOnInit() {
    this.load();
    this.studio.projects({ reelId: this.reelId }).subscribe({ next: (p) => this.studioProjects.set(p) });
    this.loadAnalysis();
    this.loadGenome();
    this.loadImprovements();
  }

  load() {
    this.api.reel(this.reelId).subscribe({
      next: (d) => {
        this.detail.set(d);
        this.duration = d.reel.durationSec;
      },
      error: (e) => this.error.set(errorText(e)),
    });
  }

  saveDuration() {
    if (!this.duration || this.duration < 1) return;
    this.api.setDuration(this.reelId, this.duration).subscribe({
      next: () => this.load(),
      error: (e) => this.error.set(errorText(e)),
    });
  }

  refresh() {
    this.run(this.api.snapshot(this.reelId));
  }

  generate() {
    this.run(this.api.generateReport(this.reelId));
  }

  loadAnalysis() {
    this.api.analysis(this.reelId).subscribe({
      next: (a) => this.analysis.set(a),
      error: () => this.analysis.set(null),
    });
  }

  loadImprovements() {
    this.api.improvements(this.reelId).subscribe({
      next: (r) => this.improvements.set(r),
      error: () => this.improvements.set(null), // ok if no previous reel or no analysis
    });
  }

  runAnalysis() {
    this.busy.set(true);
    this.api.triggerAnalysis(this.reelId, 24, true).subscribe({
      next: (a) => {
        this.analysis.set(a);
        this.busy.set(false);
        this.loadImprovements();
        if (!this.drawer()) this.openDrawer('analysis');
      },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  openDrawer(section: string) { this.drawer.set(section); }
  closeDrawer() { this.drawer.set(null); }

  genomeFilled(): number {
    const g = this.gf;
    return [g.hookType, g.firstFrameDensity, g.coverFrame, g.payoffPosition,
            g.payoffSec, g.shareTrigger, g.voicePaceWps, g.topic,
            g.hasConcreteVisual || g.hasAnswerCard ? true : null]
           .filter(v => v != null && v !== '').length;
  }

  scoreSegmentsSmall(a: AnalysisCard) {
    return this.scoreSegmentsFor(a, 24, 24, 20);
  }

  scoreSegments(a: AnalysisCard) {
    return this.scoreSegmentsFor(a, 40, 40, 34);
  }

  private scoreSegmentsFor(a: AnalysisCard, cx: number, cy: number, r: number) {
    const gap = 2;
    const parts = [
      { score: a.verdict.parts.hook,  max: 25 },
      { score: a.verdict.parts.hold,  max: 30 },
      { score: a.verdict.parts.value, max: 35 },
    ];
    const total = parts.reduce((s, p) => s + p.max, 0);
    const segs: { d: string; color: string }[] = [];
    let angle = -90;
    for (const p of parts) {
      const sweep = (p.max / total) * 360 - gap;
      const startR = (angle * Math.PI) / 180;
      const endR = ((angle + sweep) * Math.PI) / 180;
      const x1 = cx + r * Math.cos(startR), y1 = cy + r * Math.sin(startR);
      const x2 = cx + r * Math.cos(endR),   y2 = cy + r * Math.sin(endR);
      const large = sweep > 180 ? 1 : 0;
      segs.push({
        d: `M ${cx} ${cy} L ${x1} ${y1} A ${r} ${r} 0 ${large} 1 ${x2} ${y2} Z`,
        color: this.partColor(p.score, p.max) === 'good' ? '#27ae60'
             : this.partColor(p.score, p.max) === 'bad'  ? '#e74c3c' : '#f39c12',
      });
      angle += sweep + gap;
    }
    return segs;
  }

  loadGenome() {
    this.api.genome(this.reelId).subscribe({
      next: (g) => { this.gf = { ...g }; },
      error: () => {},
    });
  }

  saveGenome() {
    this.busy.set(true);
    this.genomeMsg.set(null);
    this.api.saveGenome(this.reelId, this.gf).subscribe({
      next: (g) => {
        this.gf = { ...g };
        this.busy.set(false);
        this.genomeMsg.set('Saved. Re-run analysis to see updated findings.');
      },
      error: (e) => { this.error.set(errorText(e)); this.busy.set(false); },
    });
  }

  // ── analysis card helpers ────────────────────────────────────────────────

  partColor(score: number, max: number): string {
    const r = score / max;
    if (r >= 0.6) return 'good';
    if (r >= 0.35) return 'warn';
    return 'bad';
  }

  tierLabel(tier: string): string {
    if (tier === 'cold_start_reference') return 'vs. cold-start reference';
    if (tier === 'own_median') return 'vs. your median';
    return 'vs. rolling 20';
  }

  funnelPct(s: { value: number }, all: { value: number }[]): number {
    const max = Math.max(...all.map((x) => x.value), 0.001);
    return Math.round((s.value / max) * 100);
  }

  fmtFunnel(s: { stage: string; value: number }): string {
    return this.fmtFunnelVal(s.stage, s.value);
  }

  fmtFunnelVal(stage: string, v: number): string {
    if (stage === 'views') return v >= 1000 ? `${(v / 1000).toFixed(1)}K` : String(Math.round(v));
    if (stage === 'avg_watch_sec') return `${v.toFixed(1)}s`;
    return `${(v * 100).toFixed(1)}%`;
  }

  markerX(t: number, length: number): number {
    return 20 + ((t / length) * (this.timelineW - 30));
  }

  cvrPct(value: number, stage: string): number {
    const maxes: Record<string, number> = { skip: 1, completion: 1, save_rate: 0.05, share_rate: 0.03 };
    const max = maxes[stage] ?? 1;
    return Math.min(100, Math.round((value / max) * 100));
  }

  fmtCvr(value: number, stage: string): string {
    if (stage === 'skip' || stage === 'completion') return `${(value * 100).toFixed(1)}%`;
    return `${(value * 100).toFixed(2)}%`;
  }

  private run(req: Observable<unknown>) {
    this.busy.set(true);
    this.error.set(null);
    req.subscribe({
      next: () => {
        this.busy.set(false);
        this.load();
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorText(e));
      },
    });
  }
}
