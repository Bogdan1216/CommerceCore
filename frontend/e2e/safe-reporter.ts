import type {
  FullConfig,
  FullResult,
  Reporter,
  TestCase,
  TestResult,
} from '@playwright/test/reporter';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

// Do not serialize Playwright errors, request bodies, console output or step values.
export default class SafeReporter implements Reporter {
  private results: { scenario: string; project: string; status: string }[] = [];
  private project = '';
  onBegin(config: FullConfig) {
    this.project = config.projects[0]?.name ?? 'browser';
  }
  onTestEnd(test: TestCase, result: TestResult) {
    const entry = {
      scenario: test.title,
      project: test.parent.project()?.name ?? this.project,
      status:
        result.status === 'skipped'
          ? test.annotations.some(
              (a) => a.type === 'skip' && a.description?.startsWith('NOT EXECUTED'),
            )
            ? 'NOT EXECUTED'
            : 'BLOCKED'
          : result.status === 'passed'
            ? 'PASS'
            : 'FAIL',
    };
    this.results.push(entry);
    console.log(`${entry.status} ${entry.project}: ${entry.scenario}`);
    if (entry.status === 'FAIL') {
      const phase = test.annotations.filter((a) => a.type === 'phase').at(-1)?.description;
      if (phase) console.log(`FAIL ${entry.project}: phase ${phase}`);
      const diagnostic = test.annotations.find((a) => a.type === 'diagnostic')?.description;
      if (diagnostic) console.log(`FAIL ${entry.project}: diagnostic ${diagnostic}`);
      const location = result.error?.stack?.match(/(?:real|controlled)\.spec\.ts:\d+:\d+/)?.[0];
      if (location) console.log(`FAIL ${entry.project}: location ${location}`);
      const status = result.error?.message?.match(
        /Real Gateway status mismatch: expected \d+, received \d+\./,
      )?.[0];
      if (status) console.log(`FAIL ${entry.project}: ${status}`);
    }
  }
  onError(error: { message?: string }) {
    console.log(
      error.message?.includes('No tests found')
        ? 'FAIL browser runner: no tests matched selection.'
        : 'FAIL browser runner error; details withheld from public output.',
    );
  }
  onEnd(result: FullResult) {
    const directory = resolve('../.local/full-product-e2e');
    mkdirSync(directory, { recursive: true });
    writeFileSync(
      resolve(directory, `browser-${this.project}-${Date.now()}.json`),
      JSON.stringify({ status: result.status, results: this.results }, null, 2),
    );
    console.log(
      `Browser result: ${result.status}; PASS ${this.results.filter((r) => r.status === 'PASS').length}; BLOCKED ${this.results.filter((r) => r.status === 'BLOCKED').length}; NOT EXECUTED ${this.results.filter((r) => r.status === 'NOT EXECUTED').length}; FAIL ${this.results.filter((r) => r.status === 'FAIL').length}`,
    );
  }
}
