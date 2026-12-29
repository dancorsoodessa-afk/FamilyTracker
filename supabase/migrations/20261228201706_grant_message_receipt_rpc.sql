grant execute on function private.device_send_message(uuid, text, uuid, text) to authenticated;
grant execute on function private.device_get_messages(uuid, text, uuid) to authenticated;
grant execute on function private.device_mark_messages_read(uuid, text, uuid) to authenticated;