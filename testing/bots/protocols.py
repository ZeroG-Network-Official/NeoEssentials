"""Packet numbers per Minecraft version, so the same bots can join 1.21.1 and the 26.x servers.

The bot asks the server which protocol it speaks (a status ping) and picks the matching entry.
Set NE_PROTOCOL to skip the ping. The 26.x numbers come from each server jar's own report:
    java -DbundlerMainClass=net.minecraft.data.Main -jar minecraft_<version>_server.jar --reports
which writes reports/packets.json. Add a version by copying the numbers from that file.

Layout changes after 1.21.1 that the bot handles (checked against the 26.3 game code):
  - player_position starts with the teleport id (1.21.1 had it last),
  - use_item_on has a world-border flag after "inside",
  - the player sends player_loaded once it is in the world,
  - from 26.3 accept_teleportation also carries the position and rotation the player ends up with
    (the server takes them as the player's own movement), so the bot sends back where it was put.
A bot that is dead (set_health with 0 health) asks to respawn with client_command, as the Respawn
button does; a bot left dead by an earlier test can't be teleported otherwise.
"""

_LOGIN = {"login_compression": 0x03, "login_finished": 0x02, "custom_query": 0x04, "login_disconnect": 0x00,
          "hello": 0x00, "login_acknowledged": 0x03, "custom_query_answer": 0x02}

PROFILES = {
    767: dict(_LOGIN, name="1.21.1", new_layout=False,
              c_select_known_packs=0x0E, c_cfg_keep_alive=0x04, c_ping=0x05, c_finish_configuration=0x03,
              c_cfg_disconnect=0x02, c_code_of_conduct=None,
              s_select_known_packs=0x07, s_cfg_keep_alive=0x04, s_pong=0x05, s_finish_configuration=0x03,
              s_accept_code_of_conduct=None,
              c_keep_alive=0x26, c_player_position=0x40, c_disconnect=0x1D, c_system_chat=0x6C,
              c_open_screen=0x33, c_container_set_content=0x13,
              s_keep_alive=0x18, s_accept_teleportation=0x00, s_chat_command=0x04, s_container_click=0x0E,
              s_container_close=0x0F, s_use_item_on=0x38, s_player_action=0x24, s_player_loaded=None,
              c_set_health=0x5D, s_client_command=0x09),
}


def _v26(name, known_packs, code_of_conduct, keep_alive, position, chat, screen, health, accept_with_position=False):
    return dict(_LOGIN, name=name, new_layout=True, accept_with_position=accept_with_position,
                c_select_known_packs=known_packs, c_cfg_keep_alive=4, c_ping=5, c_finish_configuration=3,
                c_cfg_disconnect=2, c_code_of_conduct=code_of_conduct,
                s_select_known_packs=7, s_cfg_keep_alive=4, s_pong=5, s_finish_configuration=3,
                s_accept_code_of_conduct=9,
                c_keep_alive=keep_alive, c_player_position=position, c_disconnect=32, c_system_chat=chat,
                c_open_screen=screen, c_container_set_content=18,
                s_keep_alive=28, s_accept_teleportation=0, s_chat_command=7, s_container_click=18,
                s_container_close=19, s_use_item_on=66, s_player_action=41, s_player_loaded=44,
                c_set_health=health, s_client_command=12)


PROFILES[775] = _v26("26.1.2", 14, 19, 44, 72, 121, 59, 104)
PROFILES[776] = _v26("26.2", 14, 19, 44, 72, 121, 59, 104)
PROFILES[777] = _v26("26.3", 15, 20, 45, 73, 124, 60, 106, accept_with_position=True)
