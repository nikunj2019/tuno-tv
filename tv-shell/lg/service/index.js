'use strict';

// webos-service is supplied by the TV. No server socket or remote relay.
const Service = require('webos-service');
const makeHandler = require('./transport').makeHandler;
const service = new Service('com.inditv.player.service');
service.register('request', makeHandler());
