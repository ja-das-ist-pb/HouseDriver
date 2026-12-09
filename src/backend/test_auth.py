import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from src.backend import crud
from src.backend.main import app, login, register
from src.backend.model import Credentials


class AuthAPITest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.db_path_patch = patch.object(
            crud, "DB_PATH", Path(self.temp_dir.name) / "users.db"
        )
        self.db_path_patch.start()
        crud.db_init()

    def tearDown(self):
        self.db_path_patch.stop()
        self.temp_dir.cleanup()

    def test_signup_creates_user_and_rejects_duplicate(self):
        credentials = Credentials(username="demo", password="test-password")

        result = register(credentials)
        duplicate = register(credentials)
        stored_user = crud.get_user("demo")

        self.assertTrue(result["status"])
        self.assertEqual(result["user"]["username"], "demo")
        self.assertNotIn("passwordHash", result["user"])
        self.assertFalse(duplicate["status"])
        self.assertIsNotNone(stored_user)
        self.assertNotEqual(stored_user.passwordHash, credentials.password)

    def test_login_accepts_correct_password_and_rejects_invalid_credentials(self):
        register(Credentials(username="demo", password="test-password"))

        success = login(Credentials(username="demo", password="test-password"))
        wrong_password = login(Credentials(username="demo", password="wrong-password"))
        unknown_user = login(Credentials(username="missing", password="test-password"))

        self.assertTrue(success["status"])
        self.assertFalse(wrong_password["status"])
        self.assertFalse(unknown_user["status"])
        self.assertEqual(
            wrong_password["information"], unknown_user["information"]
        )

    def test_client_endpoints_are_registered(self):
        endpoints = {
            (route.path, method)
            for route in app.routes
            for method in getattr(route, "methods", set())
        }

        self.assertIn(("/user/register", "POST"), endpoints)
        self.assertIn(("/user/login", "POST"), endpoints)


if __name__ == "__main__":
    unittest.main()
