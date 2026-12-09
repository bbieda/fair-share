<?php
// Copy to ~/fairshare-config.php on the server (NOT into the web folder), chmod 600, and fill it in.
// Never commit the filled-in copy: it holds the database password and the Gemini key.
return [
    'db_host' => 'mysql.agh.edu.pl',
    'db_port' => 3306,
    'db_name' => 'NAZWA_BAZY',
    'db_user' => 'UZYTKOWNIK_BAZY',
    'db_pass' => 'HASLO_BAZY',
    // Google AI Studio key: receipt scanner AI step, item names and spending summaries (docs/ai.md).
    // Empty = the scanner uses ML Kit + rules only, item names stay as read, no summaries.
    'gemini_api_key' => '',
    // optional: 'gemini_models' => ['gemini-3.5-flash-lite', 'gemini-3.1-flash-lite'],
    // optional: 'gemini_daily_limit' => 60,          // per account
    // optional: 'gemini_global_daily_limit' => 300,  // whole server
    // optional: 'polish_models' => ['gemma-4-26b-a4b-it', 'gemma-4-31b-it', 'gemini-3.5-flash-lite', 'gemini-3.1-flash-lite'],
    // optional: 'ai_polish_daily_limit' => 150, 'ai_polish_global_daily_limit' => 3000,
    // optional: 'insights_models' => ['gemini-4-hydrogen', 'gemini-3.8-flash', 'gemma-4-31b-it', 'gemini-3.5-flash-lite'],
    // optional: 'ai_insights_daily_limit' => 12, 'ai_insights_global_daily_limit' => 60,
    // optional: 'gemini_ip' => 'v6',  // which address to call Google from first ('v4' default); the other one
    //                                  // is tried when Google answers "User location is not supported"
];
