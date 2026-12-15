include $(TOPDIR)/rules.mk

PKG_NAME:=materialspeed
PKG_VERSION:=1.0.1
PKG_RELEASE:=1

PKG_LICENSE:=MIT
PKG_MAINTAINER:=MaterialSpeed

include $(INCLUDE_DIR)/package.mk

define Package/materialspeed
  SECTION:=net
  CATEGORY:=Network
  TITLE:=MaterialSpeed local network speedtest server
  URL:=https://github.com/mewmrow/MaterialSpeed
  DEPENDS:=+libpthread
endef

define Package/materialspeed/description
  Ultra-compact pure-C local network speedtest HTTP server with an
  embedded Material 3 Expressive web interface.
endef

define Package/materialspeed/conffiles
/etc/config/materialspeed
endef

define Build/Prepare
	mkdir -p $(PKG_BUILD_DIR)/core $(PKG_BUILD_DIR)/web
	$(CP) $(CURDIR)/../../core/* $(PKG_BUILD_DIR)/core/
	$(CP) $(CURDIR)/../../web/* $(PKG_BUILD_DIR)/web/
endef

define Build/Compile
	sh $(PKG_BUILD_DIR)/core/embed_web.sh
	$(TARGET_CC) $(TARGET_CFLAGS) -std=c11 -O2 -DMS_PLATFORM_OPENWRT \
		$(PKG_BUILD_DIR)/core/materialspeed.c \
		-o $(PKG_BUILD_DIR)/materialspeed $(TARGET_LDFLAGS) -lpthread
endef

define Package/materialspeed/install
	$(INSTALL_DIR) $(1)/usr/bin
	$(INSTALL_BIN) $(PKG_BUILD_DIR)/materialspeed $(1)/usr/bin/materialspeed
	$(INSTALL_DIR) $(1)/etc/config
	$(INSTALL_CONF) ./files/materialspeed.config $(1)/etc/config/materialspeed
	$(INSTALL_DIR) $(1)/etc/init.d
	$(INSTALL_BIN) ./files/materialspeed.init $(1)/etc/init.d/materialspeed
endef

$(eval $(call BuildPackage,materialspeed))
