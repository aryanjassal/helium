package com.elementite.helium.data.local

import androidx.room3.migration.Migration
import androidx.sqlite.execSQL

val MIGRATION_3_4 = Migration(3, 4) { database ->
    val now = System.currentTimeMillis()

    // Series metadata was not extracted when version 3 books were imported.
    // Re-run metadata extraction through the durable queue so existing books
    // receive the same metadata as newly imported books.
    database.execSQL(
        """
        UPDATE import_queue
        SET stage = 0, book_id = NULL, error_code = NULL,
            error_message = NULL, updated_at = $now
        WHERE stage = 3
        """.trimIndent()
    )
    database.execSQL(
        """
        INSERT OR IGNORE INTO import_queue (
            id, source_uri, stage, book_id, error_code, error_message,
            created_at, updated_at
        )
        SELECT 'series-metadata-' || id, uri, 0, NULL, NULL, NULL, $now, $now
        FROM book_sources
        """.trimIndent()
    )
}

val MIGRATION_2_3 = Migration(2, 3) { database ->
    database.execSQL(
        """
        CREATE TABLE source_backup AS
        SELECT id, content_hash, source_uri, source_display_name,
               source_file_size, source_last_modified
        FROM books
        """.trimIndent()
    )
    database.execSQL("CREATE TABLE book_authors_backup AS SELECT * FROM book_authors")
    database.execSQL("CREATE TABLE book_series_backup AS SELECT * FROM book_series")
    database.execSQL("DROP TABLE book_authors")
    database.execSQL("DROP TABLE book_series")

    database.execSQL(
        """
        CREATE TABLE books_new (
            id TEXT NOT NULL PRIMARY KEY,
            publication_identifier TEXT,
            title TEXT NOT NULL,
            language TEXT,
            description TEXT,
            cover_file_name TEXT,
            reading_status INTEGER NOT NULL,
            progress REAL NOT NULL,
            locator TEXT,
            rating INTEGER,
            added_at INTEGER NOT NULL,
            last_opened_at INTEGER,
            total_reading_time_millis INTEGER NOT NULL
        )
        """.trimIndent()
    )
    database.execSQL(
        """
        INSERT INTO books_new
        SELECT id, publication_identifier, title, language, description,
               cover_file_name, reading_status, progress, locator, rating,
               added_at, last_opened_at, total_reading_time_millis
        FROM books
        """.trimIndent()
    )
    database.execSQL("DROP TABLE books")
    database.execSQL("ALTER TABLE books_new RENAME TO books")

    database.execSQL(
        """
        CREATE TABLE book_authors (
            book_id TEXT NOT NULL,
            author_id INTEGER NOT NULL,
            role TEXT,
            position INTEGER NOT NULL,
            PRIMARY KEY(book_id, author_id),
            FOREIGN KEY(book_id) REFERENCES books(id) ON DELETE CASCADE,
            FOREIGN KEY(author_id) REFERENCES authors(id) ON DELETE CASCADE
        )
        """.trimIndent()
    )
    database.execSQL("INSERT INTO book_authors SELECT * FROM book_authors_backup")
    database.execSQL("DROP TABLE book_authors_backup")
    database.execSQL("CREATE INDEX index_book_authors_author_id ON book_authors(author_id)")

    database.execSQL(
        """
        CREATE TABLE book_series (
            book_id TEXT NOT NULL,
            series_id INTEGER NOT NULL,
            position REAL,
            PRIMARY KEY(book_id, series_id),
            FOREIGN KEY(book_id) REFERENCES books(id) ON DELETE CASCADE,
            FOREIGN KEY(series_id) REFERENCES series(id) ON DELETE CASCADE
        )
        """.trimIndent()
    )
    database.execSQL("INSERT INTO book_series SELECT * FROM book_series_backup")
    database.execSQL("DROP TABLE book_series_backup")
    database.execSQL("CREATE INDEX index_book_series_series_id ON book_series(series_id)")

    database.execSQL(
        """
        CREATE TABLE book_sources (
            id TEXT NOT NULL PRIMARY KEY,
            book_id TEXT NOT NULL,
            uri TEXT NOT NULL,
            display_name TEXT NOT NULL,
            file_size INTEGER NOT NULL,
            last_modified INTEGER,
            content_hash TEXT NOT NULL,
            availability INTEGER NOT NULL,
            last_checked_at INTEGER NOT NULL,
            FOREIGN KEY(book_id) REFERENCES books(id) ON DELETE CASCADE
        )
        """.trimIndent()
    )
    database.execSQL(
        """
        INSERT INTO book_sources
        SELECT id, id, source_uri, source_display_name, source_file_size,
               source_last_modified, content_hash, 0, added_at
        FROM source_backup JOIN books USING(id)
        """.trimIndent()
    )
    database.execSQL("DROP TABLE source_backup")
    database.execSQL("CREATE INDEX index_book_sources_book_id ON book_sources(book_id)")
    database.execSQL("CREATE UNIQUE INDEX index_book_sources_uri ON book_sources(uri)")
    database.execSQL("CREATE INDEX index_book_sources_content_hash ON book_sources(content_hash)")

    database.execSQL(
        """
        CREATE TABLE import_queue (
            id TEXT NOT NULL PRIMARY KEY,
            source_uri TEXT NOT NULL,
            stage INTEGER NOT NULL,
            book_id TEXT,
            error_code TEXT,
            error_message TEXT,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )
        """.trimIndent()
    )
    database.execSQL(
        "CREATE UNIQUE INDEX index_import_queue_source_uri ON import_queue(source_uri)"
    )
}

/** Add global preferences without altering the existing library or reading positions. */
val MIGRATION_4_5 = Migration(4, 5) { database ->
    database.execSQL(
        """
        CREATE TABLE IF NOT EXISTS user_preferences (
            id INTEGER NOT NULL PRIMARY KEY,
            fontFamily TEXT NOT NULL,
            fontSize REAL NOT NULL,
            lineHeight REAL NOT NULL,
            alignment TEXT NOT NULL,
            theme TEXT NOT NULL,
            brightness REAL
        )
        """.trimIndent()
    )
}

val MIGRATION_5_6 = Migration(5, 6) { database ->
    database.execSQL("ALTER TABLE user_preferences ADD COLUMN pageAnimation TEXT NOT NULL DEFAULT 'Slide'")
}
