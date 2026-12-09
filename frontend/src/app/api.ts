import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

export interface Account {
  id: number;
  username: string;
  accountType: string;
  followersCount: number | null;
  mediaCount: number | null;
  category: string | null;
  tokenExpiresAt: string | null;
  lastSyncedAt: string | null;
  lastSyncError: string | null;
}

export interface Snapshot {
  takenAt: string;
  hoursSincePost: number;
  views: number | null;
  reach: number | null;
  likes: number | null;
  comments: number | null;
  shares: number | null;
  saved: number | null;
  reposts: number | null;
  avgWatchTimeMs: number | null;
  skipRate: number | null;
}

export interface ReelSummary {
  id: number;
  accountId: number;
  mediaId: string;
  caption: string | null;
  postedAt: string;
  permalink: string | null;
  thumbnailUrl: string | null;
  durationSec: number | null;
  latest: Snapshot | null;
  reportScore: number | null;
}

export interface MetricSet {
  views: number | null;
  reach: number | null;
  engagementRate: number | null;
  shareRate: number | null;
  saveRate: number | null;
  skipRate: number | null;
  avgWatchSec: number | null;
  completionRate: number | null;
}

export type Verdict = 'STRONG' | 'WEAK' | 'NEUTRAL';

export interface Signal {
  metric: string;
  label: string;
  value: number | null;
  median: number | null;
  ratio: number | null;
  verdict: Verdict;
  explanation: string;
}

export interface Benchmark {
  ageHours: number;
  reel: MetricSet;
  peerMedian: MetricSet;
  peerCount: number;
  signals: Signal[];
}

export interface Point {
  title: string;
  detail: string;
}

export interface Report {
  id: number;
  overallScore: number;
  summary: string;
  strongPoints: Point[];
  weakPoints: Point[];
  nextAction: string;
  source: 'ai' | 'rules';
  model: string | null;
  basedOnHours: number;
  createdAt: string;
}

export interface ReelDetail {
  reel: ReelSummary;
  snapshots: Snapshot[];
  benchmark: Benchmark | null;
  report: Report | null;
}

export interface HourScore {
  hour: number;
  avgOnlineFollowers: number | null;
  medianViews24h: number | null;
  reelsPosted: number;
  score: number;
}

export interface BestTime {
  zone: string;
  hours: HourScore[];
  topWindows: { peakHour: number; postAround: string; score: number; reason: string }[];
  daysOfFollowerData: number;
  reelsUsed: number;
  note: string;
}

export interface FunnelStage {
  stage: string;
  label: string;
  value: number;
  ref?: number;
  status: 'good' | 'warn' | 'bad' | 'neutral';
}

export interface AnalysisFix {
  rule: string;
  severity: 'high' | 'medium';
  evidence: string[];
  fix: string;
  example: string | null;
}

export interface AnalysisCard {
  reel_id: string;
  analysed_at_hours: number;
  verdict: {
    headline: string;
    score: number;
    parts: { hook: number; hold: number; value: number; conversion: number | null };
    benchmark_tier: string;
  };
  funnel: FunnelStage[];
  dropoff: {
    length_sec?: number;
    markers: { t: number; label: string; scene?: string }[];
    payoffs: { t: number; label: string }[];
  };
  fixes: AnalysisFix[];
  keep: string[];
  critic_vs_reality: { stage: string; predicted: number | null; real: number; note?: string }[];
  next_brief: null;
}

export interface Idea {
  title: string;
  topic: string;
  angle: string;
  hookType: string;
  hookLine: string;
  why: string;
}

export interface ScriptRequest {
  topic: string;
  angle: string;
  hookType: string;
  hookLine: string;
  keyPoints: string[];
  targetDurationSec: number;
  accountId: number;
}

export interface ScriptResult {
  title: string;
  topic: string;
  project: { id: number; title: string; status: string };
}

export interface UploadImprovement {
  area: string;
  current: string;
  target: string;
  why: string;
}

export interface TimeWindow {
  postAround: string;
  reason: string;
  score: number;
}

export interface HashtagStat {
  tag: string;
  avgViews24h: number;
  reelCount: number;
}

export interface PostingInsights {
  bestTimes: TimeWindow[];
  topHashtags: HashtagStat[];
  bestDurationBucket: string | null;
  bestHookStyle: string | null;
  reelsAnalyzed: number;
  note: string;
}

export interface VideoDetection {
  durationSec: number | null;
  width: number | null;
  height: number | null;
  firstFrameDensity: string | null;
  firstFrameDescription: string | null;
}

export interface UploadAnalysisResult {
  filename: string;
  fileSizeKb: number;
  critique: {
    ok: boolean;
    violations: { rule: string; statement: string; fix: string | null }[];
    warnings:   { rule: string; statement: string; fix: string | null }[];
    predicted: { skip: number; completion: number; saveRate: number; shareRate: number; score: number } | null;
  };
  improvements: UploadImprovement[];
  aiSuggestions: string | null;
  detected: VideoDetection | null;
  postingInsights: PostingInsights | null;
}

export interface RuleDelta {
  ruleId: string;
  statement: string;
  severity: string;
  status: 'fixed' | 'still_broken' | 'new' | 'ok';
}

export interface MetricDelta {
  stage: string;
  prev: number | null;
  current: number;
  delta: number | null;
  trend: 'up' | 'down' | 'flat' | 'first';
}

export interface ImprovementReport {
  reelId: number;
  prevReelId: number | null;
  scoreDelta: number;
  rules: RuleDelta[];
  metrics: MetricDelta[];
  summary: string;
}

export interface FeedbackStage {
  stage: number;
  configStage: number;
  autoStage: number;
  reelCount: number;
  note: string;
}

export interface BriefDto {
  id: number;
  status: string;
  testingGene: string | null;
  topic: string | null;
  genome: Record<string, unknown>;
  changed: Record<string, unknown> | null;
  hookOptions: string[] | null;
  createdAt: string;
}

export interface GenomeDto {
  reelId: number;
  hookType: string | null;
  firstFrameDensity: string | null;
  lengthSec: number | null;
  lengthBucket: string | null;
  setupShare: number | null;
  payoffPosition: number | null;
  payoffSec: number | null;
  conceptsPerReel: number | null;
  analogy: string | null;
  shareTrigger: string | null;
  voicePaceWps: number | null;
  maxHoldSec: number | null;
  coverFrame: string | null;
  postHourIst: number | null;
  weekday: string | null;
  topic: string | null;
  hasConcreteVisual: boolean | null;
  hasAnswerCard: boolean | null;
}

export interface InspirationPost {
  id: string;
  caption: string | null;
  captionSnippet: string | null;
  permalink: string | null;
  thumbnailUrl: string | null;
  postedAt: string | null;
  hashtag: string;
}

export interface InspirationResult {
  keyword: string;
  hashtags: string[];
  reels: InspirationPost[];
  note: string;
}

export interface ReelSearchResult {
  id: number;
  caption: string | null;
  permalink: string | null;
  thumbnailUrl: string | null;
  postedAt: string;
  views: number;
  reach: number;
  likes: number | null;
  shares: number | null;
  saved: number | null;
  skipRate: number | null;
  reportScore: number | null;
}

export interface SyncResponse {
  reelsSeen: number;
  newReels: number;
  snapshotsTaken: number;
  followerHourRows: number;
  error: string | null;
}

/** All calls go to /api, which the dev server proxies to the Spring Boot backend (see proxy.conf.json). */
@Injectable({ providedIn: 'root' })
export class Api {
  private http = inject(HttpClient);

  readonly loginUrl = '/api/auth/instagram/login';

  accounts() {
    return this.http.get<Account[]>('/api/accounts');
  }
  account(id: number) {
    return this.http.get<Account>(`/api/accounts/${id}`);
  }
  updateAccount(id: number, category: string) {
    return this.http.patch<Account>(`/api/accounts/${id}`, { category });
  }
  sync(id: number) {
    return this.http.post<SyncResponse>(`/api/accounts/${id}/sync`, {});
  }
  reels(accountId: number) {
    return this.http.get<ReelSummary[]>(`/api/accounts/${accountId}/reels`);
  }
  bestTime(accountId: number) {
    return this.http.get<BestTime>(`/api/accounts/${accountId}/best-time`);
  }
  reel(id: number) {
    return this.http.get<ReelDetail>(`/api/reels/${id}`);
  }
  setDuration(id: number, durationSec: number) {
    return this.http.patch<ReelSummary>(`/api/reels/${id}`, { durationSec });
  }
  snapshot(id: number) {
    return this.http.post<Snapshot>(`/api/reels/${id}/snapshot`, {});
  }
  generateReport(id: number) {
    return this.http.post<Report>(`/api/reels/${id}/report`, {});
  }
  analysis(reelId: number, hours = 24) {
    return this.http.get<AnalysisCard>(`/api/reels/${reelId}/analysis/${hours}`);
  }
  triggerAnalysis(reelId: number, hours = 24, force = false) {
    return this.http.post<AnalysisCard>(`/api/reels/${reelId}/analysis/${hours}?force=${force}`, {});
  }
  genome(reelId: number) {
    return this.http.get<GenomeDto>(`/api/reels/${reelId}/genome`);
  }
  saveGenome(reelId: number, body: Partial<GenomeDto>) {
    return this.http.put<GenomeDto>(`/api/reels/${reelId}/genome`, body);
  }
  ideas(accountId: number, count = 5) {
    return this.http.get<Idea[]>(`/api/ideas?accountId=${accountId}&count=${count}`);
  }
  generateScript(req: ScriptRequest) {
    return this.http.post<ScriptResult>('/api/ideas/generate-script', req);
  }
  uploadAnalyze(form: FormData) {
    return this.http.post<UploadAnalysisResult>('/api/upload-analyze', form);
  }
  improvements(reelId: number) {
    return this.http.get<ImprovementReport>(`/api/reels/${reelId}/analysis/improvements`);
  }
  feedbackStage() {
    return this.http.get<FeedbackStage>('/api/feedback/stage');
  }
  latestBrief(accountId: number, topic?: string) {
    const q = topic ? `?accountId=${accountId}&topic=${topic}` : `?accountId=${accountId}`;
    return this.http.get<BriefDto[]>(`/api/feedback/briefs${q}`);
  }
  generateBrief(accountId: number, topic?: string) {
    const q = topic ? `&topic=${topic}` : '';
    return this.http.post<BriefDto>(`/api/feedback/briefs?accountId=${accountId}${q}`, {});
  }
  approveBrief(id: number) {
    return this.http.patch<BriefDto>(`/api/feedback/briefs/${id}`, { status: 'approved' });
  }
  searchReels(accountId: number, keyword: string, limit = 10) {
    return this.http.get<ReelSearchResult[]>(`/api/accounts/${accountId}/reels/search?keyword=${encodeURIComponent(keyword)}&limit=${limit}`);
  }
  inspiration(accountId: number, keyword: string) {
    return this.http.get<InspirationResult>(`/api/accounts/${accountId}/inspiration?keyword=${encodeURIComponent(keyword)}`);
  }
}

export function errorText(e: unknown): string {
  const err = e as { error?: { error?: string }; message?: string };
  return err?.error?.error ?? err?.message ?? 'Something went wrong';
}

export function compact(n: number | null | undefined): string {
  if (n === null || n === undefined) return '–';
  return new Intl.NumberFormat('en-IN', { notation: 'compact', maximumFractionDigits: 1 }).format(n);
}

export function pct(n: number | null | undefined, digits = 1): string {
  return n === null || n === undefined ? '–' : `${n.toFixed(digits)}%`;
}

export function age(hours: number): string {
  if (hours < 1) return `${Math.round(hours * 60)}m`;
  if (hours < 48) return `${Math.round(hours)}h`;
  return `${Math.round(hours / 24)}d`;
}
