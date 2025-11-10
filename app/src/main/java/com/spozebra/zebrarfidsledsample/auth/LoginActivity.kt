package com.spozebra.zebrarfidsledsample.auth

import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.android.volley.DefaultRetryPolicy
import com.android.volley.RequestQueue
import com.android.volley.TimeoutError
import com.android.volley.toolbox.JsonObjectRequest
import com.android.volley.toolbox.Volley
import com.spozebra.zebrarfidsledsample.MainActivity
import com.spozebra.zebrarfidsledsample.R
import org.json.JSONException
import org.json.JSONObject
import com.android.volley.Request
import com.spozebra.zebrarfidsledsample.config.ApiConfig

class LoginActivity : AppCompatActivity() {

    private lateinit var emailEditText: EditText
    private lateinit var passwordEditText: EditText
    private lateinit var loginButton: Button
    private lateinit var requestQueue: RequestQueue

    companion object {

        const val PREFS_NAME = "MyAppPrefs"
        const val KEY_ACCESS_TOKEN = "accessToken"
        const val KEY_USER_ID = "userId"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        requestQueue = Volley.newRequestQueue(this)

        emailEditText = findViewById(R.id.email)
        passwordEditText = findViewById(R.id.password)
        loginButton = findViewById(R.id.btn_login)

        loginButton.setOnClickListener {
            val email = emailEditText.text.toString().trim()
            val password = passwordEditText.text.toString().trim()

            if (validateInputs(email, password)) {
                attemptLogin(email, password)
            }
        }
    }

    private fun validateInputs(email: String, password: String): Boolean {
        if (email.isEmpty()) {
            emailEditText.error = "L'email est requis"
            return false
        }

        if (password.isEmpty()) {
            passwordEditText.error = "Le mot de passe est requis"
            return false
        }

        return true
    }

    private fun getUserIdFromJWT(token: String): Int {
        return try {
            val parts = token.split(".")
            if (parts.size < 2) return -1
            val payloadEncoded = parts[1]
            val decodedBytes = Base64.decode(payloadEncoded, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val payloadJson = String(decodedBytes, Charsets.UTF_8)
            val jsonObject = JSONObject(payloadJson)
            jsonObject.optInt("sub", -1)
        } catch (e: Exception) {
            e.printStackTrace()
            -1
        }
    }

    private fun attemptLogin(username: String, password: String) {
        val jsonBody = JSONObject().apply {
            try {
                put("username", username)
                put("password", password)
            } catch (e: JSONException) {
                e.printStackTrace()
            }
        }

        val jsonObjectRequest = object : JsonObjectRequest(
            Request.Method.POST,
            ApiConfig.buildUrl(ApiConfig.LOGIN_ENDPOINT),
            jsonBody,
            { response ->
                try {
                    Log.d("LoginResponse", response.toString())

                    val token = response.getString("access_token")
                    val userId = getUserIdFromJWT(token)

                    val sharedPreferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    with(sharedPreferences.edit()) {
                        putString(KEY_ACCESS_TOKEN, token)
                        putInt(KEY_USER_ID, userId)
                        apply()
                    }

                    Log.d("LoginActivity", "userId extrait du token = $userId")
                    Toast.makeText(this, "Connexion réussie", Toast.LENGTH_SHORT).show()

                    val intent = Intent(this, MainActivity::class.java)
                    startActivity(intent)
                    finish()

                } catch (e: JSONException) {
                    Log.e("LoginJSON", "Erreur JSON: ${e.message}")
                    Toast.makeText(this, "Erreur de parsing JSON", Toast.LENGTH_SHORT).show()
                }
            },
            { error ->
                if (error is TimeoutError) {
                    Toast.makeText(this, "Server timeout - try again", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Erreur: ${error.message}", Toast.LENGTH_SHORT).show()
                }
                Log.e("LoginError", "Volley error: ${error.message}")
            }
        ) {
            override fun getHeaders(): Map<String, String> {
                return mapOf("Content-Type" to "application/json")
            }
        }

        jsonObjectRequest.retryPolicy = DefaultRetryPolicy(
            30000,
            DefaultRetryPolicy.DEFAULT_MAX_RETRIES,
            DefaultRetryPolicy.DEFAULT_BACKOFF_MULT
        )


        requestQueue.add(jsonObjectRequest)
    }
}
