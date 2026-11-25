package com.example.gps;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class HttpRequest {

    private static final String TAG = "HttpRequest";

    public static String executeGet(String targetURL) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(targetURL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);

            int status = connection.getResponseCode();
            InputStream stream = (status >= 200 && status < 300)
                    ? connection.getInputStream()
                    : connection.getErrorStream();

            if (stream == null) {
                return null;
            }

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                StringBuilder response = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    response.append(line).append('\n');
                }
                return status >= 200 && status < 300 ? response.toString() : null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Błąd zapytania HTTP", e);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public static String describeWeatherCode(int code) {
        if (code == 0) {
            return "Bezchmurnie";
        } else if (code == 1 || code == 2) {
            return "Częściowe zachmurzenie";
        } else if (code == 3) {
            return "Pochmurno";
        } else if (code == 45 || code == 48) {
            return "Mgła";
        } else if (code >= 51 && code <= 57) {
            return "Mżawka";
        } else if (code >= 61 && code <= 67) {
            return "Deszcz";
        } else if (code >= 71 && code <= 77) {
            return "Śnieg";
        } else if (code >= 80 && code <= 82) {
            return "Przelotne opady";
        } else if (code == 85 || code == 86) {
            return "Opady śniegu";
        } else if (code >= 95) {
            return "Burza";
        }
        return "Zmienna pogoda";
    }
}
