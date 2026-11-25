package com.example.gps;

import android.location.Address;
import android.location.Geocoder;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MyWeather extends AppCompatActivity {

    public static final String EXTRA_LAT = "extra_lat";
    public static final String EXTRA_LON = "extra_lon";

    private static final String TAG = "MyWeather";
    private static final double DEFAULT_LAT = 54.3520;
    private static final double DEFAULT_LON = 18.6466;

    private TextView cityText;
    private TextView updatedText;
    private TextView statusText;
    private TextView tempText;
    private TextView minTempText;
    private TextView maxTempText;
    private TextView sunriseText;
    private TextView sunsetText;
    private TextView windText;
    private TextView pressureText;
    private TextView humidityText;
    private TextView coordsText;
    private TextView errorText;
    private ProgressBar loader;
    private View mainContainer;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_my_weather);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.weather_root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (20 * getResources().getDisplayMetrics().density);
            v.setPadding(systemBars.left + pad, systemBars.top + pad, systemBars.right + pad, systemBars.bottom + pad);
            return insets;
        });

        cityText = findViewById(R.id.tv_weather_city);
        updatedText = findViewById(R.id.tv_weather_updated);
        statusText = findViewById(R.id.tv_weather_status);
        tempText = findViewById(R.id.tv_weather_temp);
        minTempText = findViewById(R.id.tv_weather_min);
        maxTempText = findViewById(R.id.tv_weather_max);
        sunriseText = findViewById(R.id.tv_weather_sunrise);
        sunsetText = findViewById(R.id.tv_weather_sunset);
        windText = findViewById(R.id.tv_weather_wind);
        pressureText = findViewById(R.id.tv_weather_pressure);
        humidityText = findViewById(R.id.tv_weather_humidity);
        coordsText = findViewById(R.id.tv_weather_coords);
        errorText = findViewById(R.id.tv_weather_error);
        loader = findViewById(R.id.weather_loader);
        mainContainer = findViewById(R.id.weather_main_container);

        ImageButton backBtn = findViewById(R.id.btn_weather_back);
        backBtn.setOnClickListener(v -> finish());

        double lat = getIntent().getDoubleExtra(EXTRA_LAT, DEFAULT_LAT);
        double lon = getIntent().getDoubleExtra(EXTRA_LON, DEFAULT_LON);

        loadWeather(lat, lon);
    }

    private void loadWeather(double lat, double lon) {
        loader.setVisibility(View.VISIBLE);
        mainContainer.setVisibility(View.GONE);
        errorText.setVisibility(View.GONE);

        executor.execute(() -> {
            String locationName = resolveLocationName(lat, lon);
            String url = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.5f&longitude=%.5f"
                            + "&current=temperature_2m,relative_humidity_2m,surface_pressure,wind_speed_10m,weather_code"
                            + "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset&timezone=auto",
                    lat, lon
            );

            String response = HttpRequest.executeGet(url);
            if (response == null) {
                runOnUiThread(this::showError);
                return;
            }

            try {
                JSONObject json = new JSONObject(response);
                JSONObject current = json.getJSONObject("current");
                JSONObject daily = json.getJSONObject("daily");

                double temp = current.getDouble("temperature_2m");
                int humidity = current.getInt("relative_humidity_2m");
                double pressure = current.getDouble("surface_pressure");
                double windSpeed = current.getDouble("wind_speed_10m");
                int weatherCode = current.getInt("weather_code");

                JSONArray minArray = daily.getJSONArray("temperature_2m_min");
                JSONArray maxArray = daily.getJSONArray("temperature_2m_max");
                JSONArray sunriseArray = daily.getJSONArray("sunrise");
                JSONArray sunsetArray = daily.getJSONArray("sunset");

                double tempMin = minArray.getDouble(0);
                double tempMax = maxArray.getDouble(0);
                String sunrise = extractTime(sunriseArray.getString(0));
                String sunset = extractTime(sunsetArray.getString(0));
                String description = HttpRequest.describeWeatherCode(weatherCode);
                String updatedAt = "Aktualizacja: " + new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(new Date());

                runOnUiThread(() -> {
                    cityText.setText(locationName);
                    updatedText.setText(updatedAt);
                    statusText.setText(description);
                    tempText.setText(String.format(Locale.US, "%.1f°C", temp));
                    minTempText.setText(String.format(Locale.US, "Min Temp: %.1f°C", tempMin));
                    maxTempText.setText(String.format(Locale.US, "Max Temp: %.1f°C", tempMax));
                    sunriseText.setText(sunrise);
                    sunsetText.setText(sunset);
                    windText.setText(String.format(Locale.US, "%.1f km/h", windSpeed));
                    pressureText.setText(String.format(Locale.US, "%.0f hPa", pressure));
                    humidityText.setText(String.format(Locale.US, "%d%%", humidity));
                    coordsText.setText(String.format(Locale.US, "%.3f\n%.3f", lat, lon));

                    loader.setVisibility(View.GONE);
                    mainContainer.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                Log.e(TAG, "Błąd parsowania danych pogodowych", e);
                runOnUiThread(this::showError);
            }
        });
    }

    private String resolveLocationName(double lat, double lon) {
        try {
            if (Geocoder.isPresent()) {
                Geocoder geocoder = new Geocoder(this, Locale.getDefault());
                @SuppressWarnings("deprecation")
                List<Address> addresses = geocoder.getFromLocation(lat, lon, 1);
                if (addresses != null && !addresses.isEmpty()) {
                    Address address = addresses.get(0);
                    String city = address.getLocality();
                    if (city == null || city.isEmpty()) {
                        city = address.getSubAdminArea();
                    }
                    if (city == null || city.isEmpty()) {
                        city = address.getAdminArea();
                    }
                    String country = address.getCountryCode();
                    if (city != null && !city.isEmpty()) {
                        return country != null ? city + ", " + country : city;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Nie udało się ustalić nazwy miejscowości", e);
        }
        return String.format(Locale.US, "%.4f, %.4f", lat, lon);
    }

    private String extractTime(String isoDateTime) {
        int tIndex = isoDateTime.indexOf('T');
        if (tIndex >= 0 && tIndex + 1 < isoDateTime.length()) {
            return isoDateTime.substring(tIndex + 1);
        }
        return isoDateTime;
    }

    private void showError() {
        loader.setVisibility(View.GONE);
        mainContainer.setVisibility(View.GONE);
        errorText.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
