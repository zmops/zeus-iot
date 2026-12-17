# server-iotdb-plugin

Built-in storage provider for Zeus IoT `iot-server` that writes history records
to Apache IoTDB 2.x using the Table model.

## Configuration

The provider is selected by `storage.selector: iotdb` and reads:

```yaml
storage:
  selector: ${ZS_STORAGE:none}
  iotdb:
    host: ${ZS_STORAGE_IOTDB_HOST:127.0.0.1}
    port: ${ZS_STORAGE_IOTDB_PORT:6667}
    user: ${ZS_STORAGE_IOTDB_USER:root}
    password: ${ZS_STORAGE_IOTDB_PASSWORD:root}
    database: ${ZS_STORAGE_IOTDB_DATABASE:zeus}
    exportDir: ${ZS_STORAGE_IOTDB_EXPORT_DIR:/home/data}
    checkpointDir: ${ZS_STORAGE_IOTDB_CHECKPOINT_DIR:data/iotdb-checkpoints}
```

## Data model

Each table has `deviceid STRING TAG` and `itemid STRING TAG` tags and a typed
`value` field:

| Zeus model | IoTDB table | `value` type |
| --- | --- | --- |
| `history` | `history` | `DOUBLE` |
| `history_uint` | `history_uint` | `INT64` |
| `history_str` | `history_str` | `STRING` |
| `history_text` | `history_text` | `STRING` |

The row time is the epoch-millisecond `clock` value. The provider creates the
database and tables at startup, including an additional STRING value_u64
column for unsigned history. The scheduled reader commits its byte offset only
after all tables succeed. Keep the export files and a persistent checkpoint
directory available until ingestion completes. Zabbix type 2 (log) maps to
history_text; unknown history types are logged and skipped. Set exportDir to
"-" to use the storage SPI alone.

## Compatibility and scope

- Apache IoTDB 2.0.x (tested with 2.0.10), Table model, native session protocol
  (Thrift, default port 6667).
- Java 8.
- The companion web overlay reads device history, latest values and dashboard counts.
- Item tags and host groups are not stored.
