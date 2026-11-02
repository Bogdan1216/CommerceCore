import type { Page } from '@playwright/test';

// Only the provider JavaScript boundary is simulated; use with real Gateway calls or controlled API tests.
export async function providerFixture(page: Page, confirmed: () => void) {
  await page.exposeFunction('confirmControlledPayment', confirmed);
  await page.route('https://js.stripe.com/**', (route) =>
    route.fulfill({
      contentType: 'application/javascript',
      body: `window.Stripe=function(){return {elements:function(){return {submit:async function(){return {}},create:function(){var h={};return {on:function(n,f){h[n]=f},off:function(){},mount:function(n){n.textContent='Controlled payment provider fixture';queueMicrotask(function(){if(h.ready)h.ready({})})},destroy:function(){},unmount:function(){},update:function(){}}},update:function(){}}},createToken:function(){},createPaymentMethod:function(){},confirmCardPayment:function(){},confirmCardSetup:function(){},confirmPayment:async function(){await window.confirmControlledPayment();return {paymentIntent:{status:'succeeded'}}}}};`,
    }),
  );
}
