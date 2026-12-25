'use strict';

// webos-service is supplied by the TV. No server socket or remote relay.
var Service = require('webos-service');
var makeHandler = require('./transport').makeHandler;
var service = new Service('com.inditv.player.service');
service.register('request', makeHandler());
