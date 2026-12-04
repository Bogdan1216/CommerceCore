"""Offline checks for the optional sandbox runner's HTTP safety boundary."""
import io
import json
import unittest
import urllib.error
import urllib.response
from unittest.mock import patch

from run import Failure, Suite


class StripeProtocolTests(unittest.TestCase):
    def setUp(self):
        self.suite = object.__new__(Suite)
        self.suite.external_key = "sk_test_fixture"
        self.suite.api_version = "fixture-version"

    def rejection(self, status):
        return urllib.error.HTTPError("https://api.stripe.com/v1/payment_intents/pi_fixture/confirm",
                                      status, "fixture rejection", {},
                                      io.BytesIO(json.dumps({"error": {"code": "card_declined"}}).encode()))

    def test_accepts_an_explicitly_expected_decline_response(self):
        with patch("run.urllib.request.urlopen", side_effect=self.rejection(402)):
            response = self.suite.stripe_request("payment_intents/pi_fixture/confirm",
                                                 {"payment_method": "pm_card_visa_chargeDeclined"}, expected_status=402)
        self.assertEqual("card_declined", response["error"]["code"])

    def test_does_not_treat_authorization_failure_as_a_decline(self):
        with patch("run.urllib.request.urlopen", side_effect=self.rejection(401)):
            with self.assertRaises(Failure):
                self.suite.stripe_request("payment_intents/pi_fixture/confirm", {}, expected_status=402)

    def test_rejects_live_provider_responses(self):
        response = urllib.response.addinfourl(io.BytesIO(b'{"livemode":true}'), {},
                                              "https://api.stripe.com/v1/payment_intents/pi_fixture", 200)
        with patch("run.urllib.request.urlopen", return_value=response):
            with self.assertRaises(Failure):
                self.suite.stripe_request("payment_intents/pi_fixture")

    def test_rejects_live_keys_before_any_provider_request(self):
        self.suite.external_key = "sk_live_fixture"
        with patch("run.urllib.request.urlopen") as provider:
            with self.assertRaises(Failure):
                self.suite.stripe_request("payment_intents/pi_fixture")
            provider.assert_not_called()


if __name__ == "__main__":
    unittest.main()
